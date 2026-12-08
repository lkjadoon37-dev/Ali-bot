package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import com.priceaction.ai.Signal
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * OHLC-only price-action engine. Candlestick names are descriptive evidence, not guarantees.
 * Multi-candle reversal patterns receive weight only when their preceding context supports them.
 */
class PriceActionEngine(
    private val roundStep: Double = 0.005,
    private val roundToleranceFraction: Double = 0.12
) {
    private data class Pattern(val name: String, val side: Int, val weight: Double, val note: String)

    fun analyze(
        current: Candle,
        previous: List<Candle>,
        priceScaleCalibrated: Boolean = false,
        ocrLabelsCount: Int = 2,
        coordinateCalibrationVerified: Boolean = true,
        cooldownActive: Boolean = false
    ): Signal {
        val reasons = mutableListOf<String>()
        val calibrationFailure = when {
            ocrLabelsCount <= 0 -> "NO_TRADE: OCR price-axis labels unavailable"
            !coordinateCalibrationVerified -> "NO_TRADE: chart coordinate calibration is unverified"
            else -> null
        }
        if (calibrationFailure != null) {
            return Signal(Direction.WAIT, 0, listOf(calibrationFailure), 0, 0,
                "CALIBRATION BLOCKED", "NOT CALIBRATED", levelWarning = calibrationFailure)
        }
        if (cooldownActive) {
            return Signal(Direction.WAIT, 0, listOf("NO_TRADE: post-loss cooldown is active"),
                0, 0, "COOLDOWN", "NOT CALIBRATED")
        }
        val recentRangesForChop = (previous + current).takeLast(6).map { it.range }.sorted()
        val medianRangeForChop = recentRangesForChop.getOrNull(recentRangesForChop.size / 2) ?: current.range
        val lowDisplacementBars = (previous + current).takeLast(5).count {
            it.range < medianRangeForChop * 0.55 && it.bodyRatio < 0.45
        }
        if (lowDisplacementBars >= 3) {
            return Signal(Direction.WAIT, 0,
                listOf("NO_TRADE: anti-chop filter blocked ${lowDisplacementBars}/5 low-displacement bars"),
                0, 0, "LOW DISPLACEMENT", "NOT CALIBRATED")
        }
        val range = current.range
        val bodyRatio = current.bodyRatio
        val upperRatio = current.upperWick / range
        val lowerRatio = current.lowerWick / range
        val closePos = current.closeLocation
        var bull = 0.0
        var bear = 0.0
        var candleType = "MIXED"

        if (bodyRatio >= 0.78 && upperRatio <= 0.12 && lowerRatio <= 0.12) {
            if (current.bullish) { bull += 42.0; candleType = "BULLISH MARUBOZU"; reasons += "Large bullish body with very small wicks" }
            else if (current.bearish) { bear += 42.0; candleType = "BEARISH MARUBOZU"; reasons += "Large bearish body with very small wicks" }
        } else {
            if (current.bullish) bull += 12.0
            if (current.bearish) bear += 12.0
        }

        if (closePos >= 0.82) { bull += 18.0; reasons += "Close near candle high" }
        if (closePos <= 0.18) { bear += 18.0; reasons += "Close near candle low" }
        if (lowerRatio >= 0.45 && closePos >= 0.60) { bull += 24.0; candleType = "BULLISH WICK REJECTION"; reasons += "Long lower wick rejected lower prices" }
        if (upperRatio >= 0.45 && closePos <= 0.40) { bear += 42.0; candleType = "BEARISH WICK REJECTION"; reasons += "Long upper wick rejected higher prices" }

        val history = previous.takeLast(5)
        val trendUp = history.size >= 3 && history.zipWithNext().count { (a, b) -> b.close > a.close } >= 2
        val trendDown = history.size >= 3 && history.zipWithNext().count { (a, b) -> b.close < a.close } >= 2
        val patterns = detectPatterns(current, previous, trendUp, trendDown) + detectChartPatterns(current, previous)
        val reversalPatterns = setOf("BULLISH ENGULFING","BEARISH ENGULFING","HAMMER","HANGING MAN","INVERTED HAMMER","SHOOTING STAR","BULLISH HARAMI","BEARISH HARAMI","PIERCING LINE","DARK CLOUD COVER","TWEEZER BOTTOM","TWEEZER TOP","MORNING STAR","EVENING STAR","OUTSIDE BAR","DRAGONFLY DOJI","GRAVESTONE DOJI","THREE INSIDE UP","THREE INSIDE DOWN","THREE OUTSIDE UP","THREE OUTSIDE DOWN","BULLISH ABANDONED BABY","BEARISH ABANDONED BABY")
        // A pattern is actionable on the candle that completes it. That candle
        // must be fully closed; do not wait for an additional confirmation candle.
        patterns.forEach { p ->
            if (p.side > 0) bull += p.weight else if (p.side < 0) bear += p.weight
            reasons += p.name + ": " + p.note
            if (p.weight >= 16.0 || candleType == "MIXED") candleType = p.name
        }
        val hasBullishCompletedPattern = patterns.any { it.side > 0 && it.weight >= 16.0 }
        val hasBearishCompletedPattern = patterns.any { it.side < 0 && it.weight >= 16.0 }
        if (hasBullishCompletedPattern) reasons += "BUY setup completed on this closed candle"
        if (hasBearishCompletedPattern) reasons += "SELL setup completed on this closed candle"
        // Recent closed-candle sequence is stronger context than an isolated old pattern.
        // Momentum is one weighted factor only; mixed colours in the latest candles do not force WAIT.
        val sequence = (previous + current).takeLast(5)
        val greenCount = sequence.count { it.bullish }
        val redCount = sequence.count { it.bearish }
        val risingCloses = sequence.zipWithNext().count { (a, b) -> b.close > a.close }
        val fallingCloses = sequence.zipWithNext().count { (a, b) -> b.close < a.close }
        val strongBullMomentum = sequence.size >= 5 && greenCount >= 4 && risingCloses >= 2 && current.bullish
        val strongBearMomentum = sequence.size >= 5 && redCount >= 4 && fallingCloses >= 2 && current.bearish
        if (strongBullMomentum) {
            bull += 38.0
            reasons += "Confirmed bullish momentum: at least 4 of the last 5 closed candles are green"
            candleType = if (candleType == "MIXED") "BULLISH MOMENTUM" else candleType
        }
        if (strongBearMomentum) {
            bear += 38.0
            reasons += "Confirmed bearish momentum: at least 4 of the last 5 closed candles are red"
            candleType = if (candleType == "MIXED") "BEARISH MOMENTUM" else candleType
        }
        val momentumConflict = (greenCount >= 4 && current.bearish) || (redCount >= 4 && current.bullish)
        if (momentumConflict) reasons += "Momentum conflict: latest closed candle opposes the dominant sequence; wait for confirmation"

        val prev = previous.lastOrNull()
        if (prev != null) {
            val avgRange = history.map { it.range }.average().takeIf { it > 0.0 } ?: prev.range
            if (current.range > avgRange * 1.35) {
                if (current.bullish) bull += 8.0 else if (current.bearish) bear += 8.0
                reasons += "Current range expanded versus recent candles"
            }
        }

        var roundEvent = "NOT CALIBRATED"
        if (priceScaleCalibrated && roundStep > 0.0) {
            val nearest = (current.close / roundStep).roundToInt() * roundStep
            val distance = if (nearest in current.low..current.high) 0.0 else minOf(abs(current.close - nearest), abs(current.high - nearest), abs(current.low - nearest))
            if (distance <= roundStep * roundToleranceFraction) {
                val touchedFromBelow = current.high >= nearest && current.open < nearest
                val touchedFromAbove = current.low <= nearest && current.open > nearest
                roundEvent = when {
                    touchedFromBelow && current.close < nearest && current.upperWick > current.body -> "ROUND NUMBER REJECTION DOWN"
                    touchedFromAbove && current.close > nearest && current.lowerWick > current.body -> "ROUND NUMBER REJECTION UP"
                    current.close > nearest && current.open < nearest -> "ROUND NUMBER BREAK UP"
                    current.close < nearest && current.open > nearest -> "ROUND NUMBER BREAK DOWN"
                    else -> "NEAR ROUND NUMBER"
                }
                when (roundEvent) {
                    "ROUND NUMBER REJECTION UP" -> { bull += 14.0; reasons += roundEvent }
                    "ROUND NUMBER REJECTION DOWN" -> { bear += 14.0; reasons += roundEvent }
                    "ROUND NUMBER BREAK UP" -> { bull += 10.0; reasons += roundEvent }
                    "ROUND NUMBER BREAK DOWN" -> { bear += 10.0; reasons += roundEvent }
                }
            }
        }

        // Strong swing levels from up to 80 closed candles.
        val levels=PriceLevelAnalyzer().analyze(previous+current)
        val bullishLevelSetup=levels.supportRejection
        val bearishLevelSetup=levels.resistanceRejection
        if(levels.supportPrice!=null&&priceScaleCalibrated)reasons+="Support ${"%.6f".format(java.util.Locale.US,levels.supportPrice)} • strength ${levels.supportStrength}/100 • ${levels.supportTouches} swing tests" else if(levels.supportPrice!=null)reasons+="Support zone detected in chart-relative coordinates; calibrate price scale to show exact price"
        if(levels.resistancePrice!=null&&priceScaleCalibrated)reasons+="Resistance ${"%.6f".format(java.util.Locale.US,levels.resistancePrice)} • strength ${levels.resistanceStrength}/100 • ${levels.resistanceTouches} swing tests" else if(levels.resistancePrice!=null)reasons+="Resistance zone detected in chart-relative coordinates; calibrate price scale to show exact price"
        if(levels.supportNear)reasons+="SUPPORT WARNING: avoid PUT until a confirmed close breaks support"
        if(levels.resistanceNear)reasons+="RESISTANCE WARNING: avoid CALL until a confirmed close breaks resistance"
        if(levels.supportRejection){reasons+="Confirmed bullish rejection from repeated support";candleType="BULLISH SUPPORT REJECTION"}
        if(levels.resistanceRejection){reasons+="Confirmed bearish rejection from repeated resistance";candleType="BEARISH RESISTANCE REJECTION"}
        if(levels.supportBreakConfirmed)reasons+="Support break confirmed by two consecutive closed candles"
        if(levels.resistanceBreakConfirmed)reasons+="Resistance break confirmed by two consecutive closed candles"

        // Score agreement across independently detected market-structure factors.
        val analyzedCandles = previous + current
        val swingStructure = SwingStructureAnalyzer().analyze(analyzedCandles)
        val smartMoneyZones = SmartMoneyConceptAnalyzer().analyze(analyzedCandles)
        val confluence = MarketConfluenceAnalyzer().analyze(
            analyzedCandles, levels, swingStructure, smartMoneyZones
        )
        bull += confluence.bullishScore.toDouble()
        bear += confluence.bearishScore.toDouble()
        reasons += confluence.summary
        reasons += confluence.bullishEvidence
        reasons += confluence.bearishEvidence
        val conflictingLevelSetups = bullishLevelSetup && bearishLevelSetup
        val activeBullishFvg = smartMoneyZones.any {
            it.kind == "FVG" && it.direction == "BULLISH" &&
                it.status == "OPEN" &&
                current.high >= it.bottomPrice && current.low <= it.topPrice
        }
        val activeBearishFvg = smartMoneyZones.any {
            it.kind == "FVG" && it.direction == "BEARISH" &&
                it.status == "OPEN" &&
                current.high >= it.bottomPrice && current.low <= it.topPrice
        }
        val opposingStructureConflict =
            (current.bearish && activeBullishFvg && !levels.supportBreakConfirmed) ||
            (current.bullish && activeBearishFvg && !levels.resistanceBreakConfirmed)
        if (opposingStructureConflict) {
            reasons += "OPPOSING STRUCTURE CONFLICT: active FVG opposes candle direction without confirmed structure break"
        }

        // Trigger on the exact closed candle that completes a strong pattern.
        // Do not impose an arbitrary 12-candle wait or require a later candle.
        val confirmationCandles = (previous + current).takeLast(12)
        val trendCandles = confirmationCandles.takeLast(8)
        val trendRises = trendCandles.zipWithNext().count { (a, b) -> b.close > a.close }
        val trendFalls = trendCandles.zipWithNext().count { (a, b) -> b.close < a.close }
        val bullishTrendConfirmation = trendCandles.size >= 5 && trendRises >= 2 && trendCandles.last().close > trendCandles.first().close
        val bearishTrendConfirmation = trendCandles.size >= 5 && trendFalls >= 2 && trendCandles.last().close < trendCandles.first().close
        val priorRange = previous.takeLast(8)
        val bullishBreakoutConfirmation = priorRange.isNotEmpty() && current.close > priorRange.maxOf { it.high }
        val bearishBreakoutConfirmation = priorRange.isNotEmpty() && current.close < priorRange.minOf { it.low }
        val bullishLevelConfirmation = bullishLevelSetup || levels.resistanceBreakConfirmed || roundEvent == "ROUND NUMBER BREAK UP"
        val bearishLevelConfirmation = bearishLevelSetup || levels.supportBreakConfirmed || roundEvent == "ROUND NUMBER BREAK DOWN"
        val bullishConfluenceConfirmation = confluence.bullishScore >= 12
        val bearishConfluenceConfirmation = confluence.bearishScore >= 12
        val bullishVotes = listOf(
            bullishTrendConfirmation, strongBullMomentum, bullishBreakoutConfirmation,
            hasBullishCompletedPattern, bullishLevelConfirmation, bullishConfluenceConfirmation
        ).count { it }
        val bearishVotes = listOf(
            bearishTrendConfirmation, strongBearMomentum, bearishBreakoutConfirmation,
            hasBearishCompletedPattern, bearishLevelConfirmation, bearishConfluenceConfirmation
        ).count { it }
        val bullishStructureAlignment = swingStructure.summary.contains("HH / HL")
        val bearishStructureAlignment = swingStructure.summary.contains("LH / LL")
        val bullishCloseMomentum = current.bullish && current.closeLocation >= 0.60 && !momentumConflict
        val bearishCloseMomentum = current.bearish && current.closeLocation <= 0.40 && !momentumConflict
        val bullishConfirmed = bullishVotes >= 4 && bullishStructureAlignment &&
            bullishLevelConfirmation && bullishCloseMomentum && bull - bear >= 24.0
        val bearishConfirmed = bearishVotes >= 4 && bearishStructureAlignment &&
            bearishLevelConfirmation && bearishCloseMomentum && bear - bull >= 24.0

        // Named, independently explainable triggers run on this fully closed candle.
        // The legacy 4/6 structure gate remains only as a fallback, not a veto
        // over a completed candle pattern or a validated OB/FVG retest reaction.
        val bullishPatternTrigger = hasBullishCompletedPattern && current.bullish && current.closeLocation >= 0.55
        val bearishPatternTrigger = hasBearishCompletedPattern && current.bearish && current.closeLocation <= 0.45
        fun zoneTouched(zone: SmartMoneyZone): Boolean =
            current.high >= zone.bottomPrice && current.low <= zone.topPrice
        val bullishObReaction = smartMoneyZones.any { z ->
            z.kind == "OB" && z.direction == "BULLISH" && z.status != "INVALID" &&
                zoneTouched(z) && current.bullish && current.closeLocation >= 0.60 &&
                current.close > (z.topPrice + z.bottomPrice) / 2.0
        }
        val bearishObReaction = smartMoneyZones.any { z ->
            z.kind == "OB" && z.direction == "BEARISH" && z.status != "INVALID" &&
                zoneTouched(z) && current.bearish && current.closeLocation <= 0.40 &&
                current.close < (z.topPrice + z.bottomPrice) / 2.0
        }
        val bullishFvgReaction = smartMoneyZones.any { z ->
            z.kind == "FVG" && z.direction == "BULLISH" && z.status != "FILLED" && z.status != "INVALID" &&
                zoneTouched(z) && current.bullish && current.closeLocation >= 0.60 &&
                current.close > (z.topPrice + z.bottomPrice) / 2.0
        }
        val bearishFvgReaction = smartMoneyZones.any { z ->
            z.kind == "FVG" && z.direction == "BEARISH" && z.status != "FILLED" && z.status != "INVALID" &&
                zoneTouched(z) && current.bearish && current.closeLocation <= 0.40 &&
                current.close < (z.topPrice + z.bottomPrice) / 2.0
        }
        val bullishNamedSetup = bullishPatternTrigger || bullishObReaction || bullishFvgReaction
        val bearishNamedSetup = bearishPatternTrigger || bearishObReaction || bearishFvgReaction
        val bullishTrigger = bullishNamedSetup || bullishConfirmed
        val bearishTrigger = bearishNamedSetup || bearishConfirmed
        val conflictingTriggers = bullishTrigger && bearishTrigger

        reasons += "Same-candle confirmation: BUY " + bullishVotes + "/6, SELL " + bearishVotes + "/6 factors (legacy confluence score)"
        if (bullishPatternTrigger) reasons.add(0, "SIGNAL BASIS: BULLISH CANDLESTICK PATTERN • " + patterns.filter { it.side > 0 && it.weight >= 16.0 }.joinToString(", ") { it.name })
        if (bearishPatternTrigger) reasons.add(0, "SIGNAL BASIS: BEARISH CANDLESTICK PATTERN • " + patterns.filter { it.side < 0 && it.weight >= 16.0 }.joinToString(", ") { it.name })
        if (bullishObReaction) reasons.add(0, "SIGNAL BASIS: BULLISH ORDER BLOCK RETEST + bullish rejection close")
        if (bearishObReaction) reasons.add(0, "SIGNAL BASIS: BEARISH ORDER BLOCK RETEST + bearish rejection close")
        if (bullishFvgReaction) reasons.add(0, "SIGNAL BASIS: BULLISH FVG RETEST + bullish reaction close")
        if (bearishFvgReaction) reasons.add(0, "SIGNAL BASIS: BEARISH FVG RETEST + bearish reaction close")
        if (!bullishTrigger && !bearishTrigger && !bullishStructureAlignment && !bearishStructureAlignment) reasons += "NO_TRADE: swing structure is not directionally confirmed"
        if (!bullishTrigger && !bearishTrigger) reasons += "WAIT: no completed directional candle pattern, validated OB/FVG reaction, or full 4/6 confluence setup"
        if (conflictingLevelSetups) reasons += "Both support and resistance reactions detected; neither is used as a standalone trigger"
        if (opposingStructureConflict) reasons += "NO_TRADE: opposing active FVG structure has not been broken"
        if (conflictingTriggers) reasons += "NO_TRADE: bullish and bearish named setups triggered on the same closed candle"

        val buyPct = (100.0 * bull / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val sellPct = (100.0 * bear / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val difference = bull - bear
        val direction = when {
            momentumConflict || opposingStructureConflict || conflictingTriggers -> Direction.WAIT
            bullishTrigger && !bearishTrigger -> Direction.CALL
            bearishTrigger && !bullishTrigger -> Direction.PUT
            else -> Direction.WAIT
        }
        // Confidence is a rule-strength estimate, not a measured win probability.
        val confidence = when (direction) {
            Direction.CALL -> (if (bullishLevelSetup) 68 + (difference * 0.20).roundToInt() else 52 + (difference * 0.42).roundToInt()).coerceIn(50, 82)
            Direction.PUT -> (52 + abs(difference) * 0.42).roundToInt().coerceIn(50, 82)
            Direction.WAIT -> 0
        }
        if (reasons.isEmpty()) reasons += "No clear candle-side advantage"
        return Signal(direction,confidence,reasons,buyPct,sellPct,candleType,roundEvent,
            supportLevel=if(priceScaleCalibrated)levels.supportPrice else null,resistanceLevel=if(priceScaleCalibrated)levels.resistancePrice else null,
            supportStrength=levels.supportStrength,resistanceStrength=levels.resistanceStrength,
            supportTouches=levels.supportTouches,resistanceTouches=levels.resistanceTouches,levelWarning=if(priceScaleCalibrated)levels.warning else "PRICE SCALE NOT CALIBRATED • relative level warnings only")
    }

    private fun detectPatterns(c: Candle, prior: List<Candle>, trendUp: Boolean, trendDown: Boolean): List<Pattern> {
        val out = mutableListOf<Pattern>()
        val r = c.range
        val body = c.body
        val bodyPct = c.bodyRatio
        val upper = c.upperWick / r
        val lower = c.lowerWick / r
        val close = c.closeLocation
        val tinyBody = bodyPct <= 0.10
        val smallBody = bodyPct <= 0.30
        val p = prior.lastOrNull()
        val p2 = prior.getOrNull(prior.lastIndex - 1)
        fun add(name: String, side: Int, weight: Double, note: String) { out += Pattern(name, side, weight, note) }

        // Give dominant-wick rejection shapes priority over the broad doji label.
        if (smallBody && lower >= 0.55 && upper <= 0.18) {
            if (trendDown) add(if (tinyBody) "HAMMER" else "HAMMER", 1, 20.0, "Small body and long lower shadow after falling candles")
            else if (trendUp) add("HANGING MAN", -1, 12.0, "Long lower shadow after rising candles; needs bearish confirmation")
            else add("LOWER-WICK HAMMER SHAPE", 0, 0.0, "Hammer-like shape without clear trend context")
        } else if (smallBody && upper >= 0.55 && lower <= 0.18) {
            if (trendDown) add("INVERTED HAMMER", 1, 16.0, "Long upper shadow after falling candles; needs bullish confirmation")
            else if (trendUp) add("SHOOTING STAR", -1, 20.0, "Long upper shadow after rising candles")
            else add("UPPER-WICK STAR SHAPE", 0, 0.0, "Star-like shape without clear trend context")
        } else if (tinyBody) {
            when {
                lower >= 0.62 && upper <= 0.12 -> add("DRAGONFLY DOJI", if (trendDown) 1 else 0, 18.0, "Doji with a long lower shadow after a decline")
                upper >= 0.62 && lower <= 0.12 -> add("GRAVESTONE DOJI", if (trendUp) -1 else 0, 18.0, "Doji with a long upper shadow after a rise")
                upper >= 0.30 && lower >= 0.30 -> add("LONG-LEGGED DOJI", 0, 0.0, "Strong indecision with long shadows")
                else -> add("DOJI", 0, 0.0, "Open and close are almost equal")
            }
        }

        if (p != null) {
            val pBodyHigh = maxOf(p.open, p.close)
            val pBodyLow = minOf(p.open, p.close)
            val cBodyHigh = maxOf(c.open, c.close)
            val cBodyLow = minOf(c.open, c.close)
            val engulf = cBodyLow <= pBodyLow && cBodyHigh >= pBodyHigh && body > p.body
            if (c.bullish && p.bearish && engulf) add("BULLISH ENGULFING", 1, 24.0, "Bullish body fully covers prior bearish body")
            if (c.bearish && p.bullish && engulf) add("BEARISH ENGULFING", -1, 24.0, "Bearish body fully covers prior bullish body")
            val inside = c.high < p.high && c.low > p.low
            if (inside) add("INSIDE BAR", 0, 0.0, "Current range is contained inside previous range")
            if (c.high > p.high && c.low < p.low) add("OUTSIDE BAR", if (c.bullish && close > 0.65) 1 else if (c.bearish && close < 0.35) -1 else 0, 8.0, "Current candle exceeds both prior extremes")

            val pMid = (p.open + p.close) / 2.0
            val p2Mid = if (p2 != null) (p2.open + p2.close) / 2.0 else 0.0
            val containedBody = cBodyHigh < pBodyHigh && cBodyLow > pBodyLow
            if (p.bearish && c.bullish && containedBody) add("BULLISH HARAMI", if (trendDown) 1 else 0, 16.0, "Small bullish body sits inside prior bearish body")
            if (p.bullish && c.bearish && containedBody) add("BEARISH HARAMI", if (trendUp) -1 else 0, 16.0, "Small bearish body sits inside prior bullish body")
            if (p.bearish && c.bullish && c.open < p.low && c.close > pMid && c.close < p.open)
                add("PIERCING LINE", 1, 20.0, "Bullish candle recovers above prior body midpoint")
            if (p.bullish && c.bearish && c.open > p.high && c.close < pMid && c.close > p.open)
                add("DARK CLOUD COVER", -1, 20.0, "Bearish candle closes below prior body midpoint")

            val tolerance = maxOf(p.range, c.range) * 0.08
            if (abs(c.low - p.low) <= tolerance && trendDown) add("TWEEZER BOTTOM", 1, 16.0, "Two candles test nearly the same low")
            if (abs(c.high - p.high) <= tolerance && trendUp) add("TWEEZER TOP", -1, 16.0, "Two candles test nearly the same high")
            if (p2 != null) {
                val p2High = maxOf(p2.open, p2.close)
                val p2Low = minOf(p2.open, p2.close)
                val pHigh = maxOf(p.open, p.close)
                val pLow = minOf(p.open, p.close)
                val insideBody = pHigh < p2High && pLow > p2Low
                if (p2.bearish && insideBody && p.bullish && c.bullish && c.close > p2High)
                    add("THREE INSIDE UP", 1, 24.0, "Bullish harami followed by a bullish close above the first candle body")
                if (p2.bullish && insideBody && p.bearish && c.bearish && c.close < p2Low)
                    add("THREE INSIDE DOWN", -1, 24.0, "Bearish harami followed by a bearish close below the first candle body")
                val engulfed = pLow <= p2Low && pHigh >= p2High
                if (p2.bearish && p.bullish && engulfed && c.bullish && c.close > p.high)
                    add("THREE OUTSIDE UP", 1, 26.0, "Bullish engulfing followed by a confirming bullish candle")
                if (p2.bullish && p.bearish && engulfed && c.bearish && c.close < p.low)
                    add("THREE OUTSIDE DOWN", -1, 26.0, "Bearish engulfing followed by a confirming bearish candle")
                if (p.bodyRatio <= 0.10) {
                    if (p2.bearish && c.bullish && p.high < minOf(p2.open, p2.close) &&
                        c.low > maxOf(p2.open, p2.close))
                        add("BULLISH ABANDONED BABY", 1, 28.0, "Down-gap doji followed by an up-gap bullish candle")
                    if (p2.bullish && c.bearish && p.low > maxOf(p2.open, p2.close) &&
                        c.high < minOf(p2.open, p2.close))
                        add("BEARISH ABANDONED BABY", -1, 28.0, "Up-gap doji followed by a down-gap bearish candle")
                }
            }
        }

        if (p2 != null && p != null) {
            val p2Mid = (p2.open + p2.close) / 2.0
            val smallMiddle = p.bodyRatio <= 0.35
            if (p2.bearish && smallMiddle && c.bullish && c.close > p2Mid && (trendDown || (prior.size >= 3 && prior[prior.lastIndex - 2].close > p2.close)))
                add("MORNING STAR", 1, 26.0, "Three-candle bullish reversal with recovery above first body midpoint")
            if (p2.bullish && smallMiddle && c.bearish && c.close < p2Mid && trendUp)
                add("EVENING STAR", -1, 26.0, "Three-candle bearish reversal with close below first body midpoint")
            if (p2.bullish && p.bullish && c.bullish && p2.bodyRatio > 0.55 && p.bodyRatio > 0.45 && c.bodyRatio > 0.45 &&
                p.close > p2.close && c.close > p.close && p.upperWick < p.body && c.upperWick < c.body)
                add("THREE WHITE SOLDIERS", 1, 22.0, "Three consecutive strong bullish candles")
            if (p2.bearish && p.bearish && c.bearish && p2.bodyRatio > 0.55 && p.bodyRatio > 0.45 && c.bodyRatio > 0.45 &&
                p.close < p2.close && c.close < p.close && p.lowerWick < p.body && c.lowerWick < c.body)
                add("THREE BLACK CROWS", -1, 22.0, "Three consecutive strong bearish candles")
        }

        // Three-method continuation: strong first candle, two small counter candles,
        // then a strong close through the first candle's extreme.
        if (prior.size >= 4) {
            val a = prior[prior.lastIndex - 3]
            val b = prior[prior.lastIndex - 2]
            val d = prior[prior.lastIndex - 1]
            val pauseSmall = b.body < a.body * 0.55 && d.body < a.body * 0.55
            val pauseInside = maxOf(b.high, d.high) < a.high && minOf(b.low, d.low) > a.low
            if (a.bullish && pauseSmall && pauseInside && c.bullish && c.close > a.high)
                add("RISING THREE METHODS", 1, 22.0, "Bullish pause followed by breakout continuation")
            if (a.bearish && pauseSmall && pauseInside && c.bearish && c.close < a.low)
                add("FALLING THREE METHODS", -1, 22.0, "Bearish pause followed by breakdown continuation")
        }
        return out
    }

    /** Only completed chart formations with a confirmed close beyond their trigger are scored. */
    private fun detectChartPatterns(current: Candle, previous: List<Candle>): List<Pattern> {
        val out = mutableListOf<Pattern>()
        val data = (previous + current).takeLast(60)
        if (data.size < 12) return out
        val prior = data.dropLast(1)
        val span = (prior.maxOf { it.high } - prior.minOf { it.low }).coerceAtLeast(1e-9)
        val tolerance = span * 0.035
        data class Pivot(val index: Int, val price: Double, val high: Boolean)
        val pivots = mutableListOf<Pivot>()
        for (i in 2 until data.lastIndex - 1) {
            val x = data[i]
            val high = x.high >= data[i-1].high && x.high >= data[i-2].high &&
                x.high > data[i+1].high && x.high > data[i+2].high
            val low = x.low <= data[i-1].low && x.low <= data[i-2].low &&
                x.low < data[i+1].low && x.low < data[i+2].low
            if (high) pivots += Pivot(i, x.high, true)
            if (low) pivots += Pivot(i, x.low, false)
        }
        val highs = pivots.filter { it.high }.takeLast(4)
        val lows = pivots.filter { !it.high }.takeLast(4)
        if (highs.size >= 2) {
            val a = highs[highs.lastIndex-1]; val b = highs.last()
            val neck = prior.subList((a.index+1).coerceAtMost(prior.size), b.index.coerceAtMost(prior.size)).minOfOrNull { it.low }
            if (abs(a.price-b.price) <= tolerance && neck != null && current.close < neck)
                out += Pattern("DOUBLE TOP", -1, 28.0, "Two similar swing highs confirmed by a close below the neckline")
        }
        if (lows.size >= 2) {
            val a = lows[lows.lastIndex-1]; val b = lows.last()
            val neck = prior.subList((a.index+1).coerceAtMost(prior.size), b.index.coerceAtMost(prior.size)).maxOfOrNull { it.high }
            if (abs(a.price-b.price) <= tolerance && neck != null && current.close > neck)
                out += Pattern("DOUBLE BOTTOM", 1, 28.0, "Two similar swing lows confirmed by a close above the neckline")
        }

        if (highs.size >= 3) {
            val h = highs.takeLast(3)
            val n1 = prior.subList((h[0].index + 1).coerceAtMost(prior.size), h[1].index.coerceAtMost(prior.size)).minOfOrNull { it.low }
            val n2 = prior.subList((h[1].index + 1).coerceAtMost(prior.size), h[2].index.coerceAtMost(prior.size)).minOfOrNull { it.low }
            if (abs(h[0].price - h[1].price) <= tolerance && abs(h[1].price - h[2].price) <= tolerance &&
                n1 != null && n2 != null && current.close < minOf(n1, n2))
                out += Pattern("TRIPLE TOP", -1, 32.0, "Three similar swing highs confirmed by a close below both intervening lows")
        }
        if (lows.size >= 3) {
            val l = lows.takeLast(3)
            val n1 = prior.subList((l[0].index + 1).coerceAtMost(prior.size), l[1].index.coerceAtMost(prior.size)).maxOfOrNull { it.high }
            val n2 = prior.subList((l[1].index + 1).coerceAtMost(prior.size), l[2].index.coerceAtMost(prior.size)).maxOfOrNull { it.high }
            if (abs(l[0].price - l[1].price) <= tolerance && abs(l[1].price - l[2].price) <= tolerance &&
                n1 != null && n2 != null && current.close > maxOf(n1, n2))
                out += Pattern("TRIPLE BOTTOM", 1, 32.0, "Three similar swing lows confirmed by a close above both intervening highs")
        }
        val five = pivots.takeLast(5)
        if (five.size == 5 && five.map { it.high } == listOf(true,false,true,false,true)) {
            val neckline = (five[1].price + five[3].price) / 2.0
            if (five[2].price > five[0].price+tolerance && five[2].price > five[4].price+tolerance &&
                abs(five[0].price-five[4].price) <= tolerance*1.8 && current.close < neckline)
                out += Pattern("HEAD AND SHOULDERS", -1, 32.0, "Three-peak structure confirmed by a neckline close below")
        }
        if (five.size == 5 && five.map { it.high } == listOf(false,true,false,true,false)) {
            val neckline = (five[1].price + five[3].price) / 2.0
            if (five[2].price < five[0].price-tolerance && five[2].price < five[4].price-tolerance &&
                abs(five[0].price-five[4].price) <= tolerance*1.8 && current.close > neckline)
                out += Pattern("INVERSE HEAD AND SHOULDERS", 1, 32.0, "Three-trough structure confirmed by a neckline close above")
        }
        if (highs.size >= 3 && lows.size >= 3) {
            val h = highs.takeLast(3); val l = lows.takeLast(3)
            val fallingHighs = h[0].price > h[1].price-tolerance && h[1].price > h[2].price-tolerance
            val risingLows = l[0].price < l[1].price+tolerance && l[1].price < l[2].price+tolerance
            val flatHighs = h.maxOf { it.price }-h.minOf { it.price } <= tolerance*1.8
            val flatLows = l.maxOf { it.price }-l.minOf { it.price } <= tolerance*1.8
            if (fallingHighs && flatLows && current.close < l.last().price)
                out += Pattern("DESCENDING TRIANGLE", -1, 26.0, "Support boundary broken on a closed candle")
            if (flatHighs && risingLows && current.close > h.last().price)
                out += Pattern("ASCENDING TRIANGLE", 1, 26.0, "Resistance boundary broken on a closed candle")
            if (fallingHighs && risingLows && current.close > h.last().price)
                out += Pattern("SYMMETRICAL TRIANGLE", 1, 22.0, "Converging boundaries broken upward on a closed candle")
            if (fallingHighs && risingLows && current.close < l.last().price)
                out += Pattern("SYMMETRICAL TRIANGLE", -1, 22.0, "Converging boundaries broken downward on a closed candle")
        }
        if (prior.size >= 9) {
            val impulse = prior.takeLast(9).take(4)
            val pause = prior.takeLast(5)
            val move = impulse.last().close-impulse.first().open
            val drift = pause.last().close-pause.first().open
            if (move > span*0.22 && drift < 0.0 && current.close > pause.maxOf { it.high })
                out += Pattern("BULLISH FLAG", 1, 24.0, "Bullish impulse, downward pause, and confirmed upside breakout")
            if (move < -span*0.22 && drift > 0.0 && current.close < pause.minOf { it.low })
                out += Pattern("BEARISH FLAG", -1, 24.0, "Bearish impulse, upward pause, and confirmed downside breakout")
        }
        return out
    }
}
