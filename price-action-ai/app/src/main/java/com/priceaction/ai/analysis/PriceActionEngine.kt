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

    fun analyze(current: Candle, previous: List<Candle>, priceScaleCalibrated: Boolean = false): Signal {
        val reasons = mutableListOf<String>()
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
        val patterns = detectPatterns(current, previous, trendUp, trendDown)
        patterns.forEach { p ->
            if (p.side > 0) bull += p.weight else if (p.side < 0) bear += p.weight
            reasons += "${p.name}: ${p.note}"
            if (p.weight >= 18.0 || candleType == "MIXED") candleType = p.name
        }

        // Recent closed-candle sequence is stronger context than an isolated old pattern.
        // CALL/PUT momentum is only confirmed when the latest candle agrees with the sequence.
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

        // Level-first price action framework inspired by YTC TST / BOF / BPB:
        // 1) test/rejection at repeated support or resistance,
        // 2) failed breakout (wick through, close back inside),
        // 3) breakout pullback/retest (previous close beyond, current retest holds).
        val levelWindow = previous.takeLast(12)
        val levelAvgRange = levelWindow.map { it.range }.average()
            .takeIf { it > 0.0 } ?: current.range
        val levelTolerance = (levelAvgRange * 0.22).coerceAtLeast(1e-9)
        val lows = levelWindow.map { it.low }
        val highs = levelWindow.map { it.high }
        fun clusteredLevel(values: List<Double>): Pair<Double?, Int> {
            if (values.isEmpty()) return null to 0
            val index = values.indices.maxByOrNull { i ->
                values.count { abs(it - values[i]) <= levelTolerance }
            } ?: return null to 0
            val level = values[index]
            return level to values.count { abs(it - level) <= levelTolerance }
        }
        val (support, supportTouches) = clusteredLevel(lows)
        val (resistance, resistanceTouches) = clusteredLevel(highs)
        val atSupport = support != null && supportTouches >= 2 &&
            current.low <= support + levelTolerance && current.close >= support - levelTolerance
        val atResistance = resistance != null && resistanceTouches >= 2 &&
            current.high >= resistance - levelTolerance && current.close <= resistance + levelTolerance
        val prevClosed = previous.lastOrNull()

        // TST: touch a proven level and close away from it with rejection evidence.
        val supportBounce = atSupport && current.bullish &&
            current.close >= support!! + levelTolerance * 0.50 &&
            current.closeLocation >= 0.60 &&
            (current.lowerWick / current.range >= 0.20 || current.bodyRatio >= 0.45)
        val resistanceRejection = atResistance && current.bearish &&
            current.close <= resistance!! - levelTolerance * 0.50 &&
            current.closeLocation <= 0.40 &&
            (current.upperWick / current.range >= 0.20 || current.bodyRatio >= 0.45)

        // BOF / liquidity-sweep description: wick crosses the zone, but the candle
        // closes back on the original side. A wick alone is never treated as a break.
        val supportSweepReclaim = support != null && supportTouches >= 2 &&
            current.low < support - levelTolerance * 0.15 &&
            current.close > support + levelTolerance * 0.25 &&
            current.bullish && current.closeLocation >= 0.62
        val resistanceSweepReject = resistance != null && resistanceTouches >= 2 &&
            current.high > resistance + levelTolerance * 0.15 &&
            current.close < resistance - levelTolerance * 0.25 &&
            current.bearish && current.closeLocation <= 0.38

        // BPB: a prior CLOSED candle has broken the level; this candle retests
        // it from the other side and closes back in the breakout direction.
        val bullishRetest = resistance != null && resistanceTouches >= 2 &&
            prevClosed != null && prevClosed.close > resistance + levelTolerance * 0.30 &&
            current.low <= resistance + levelTolerance &&
            current.close > resistance + levelTolerance * 0.25 && current.bullish
        val bearishRetest = support != null && supportTouches >= 2 &&
            prevClosed != null && prevClosed.close < support - levelTolerance * 0.30 &&
            current.high >= support - levelTolerance &&
            current.close < support - levelTolerance * 0.25 && current.bearish

        val bullishLevelSetup = supportBounce || supportSweepReclaim || bullishRetest
        val bearishLevelSetup = resistanceRejection || resistanceSweepReject || bearishRetest
        val supportRiskZone = atSupport && !supportBounce && !supportSweepReclaim && !bearishRetest
        val resistanceRiskZone = atResistance && !resistanceRejection && !resistanceSweepReject && !bullishRetest

        if (support != null && supportTouches >= 2)
            reasons += "Repeated support zone identified ($supportTouches tests)"
        if (resistance != null && resistanceTouches >= 2)
            reasons += "Repeated resistance zone identified ($resistanceTouches tests)"
        if (supportBounce) reasons += "TST bullish bounce: closed bullish rejection from repeated support"
        if (supportSweepReclaim) reasons += "BOF bullish failed breakdown: swept support then closed back above it"
        if (resistanceRejection) reasons += "TST bearish rejection: closed bearish rejection from repeated resistance"
        if (resistanceSweepReject) reasons += "BOF bearish failed breakout: swept resistance then closed back below it"
        if (bullishRetest) reasons += "BPB bullish retest: former resistance held as support"
        if (bearishRetest) reasons += "BPB bearish retest: former support held as resistance"
        if (supportRiskZone) reasons += "PUT blocked: price is testing support without confirmed breakdown"
        if (resistanceRiskZone) reasons += "CALL blocked: price is testing resistance without confirmed breakout"

        if (bullishLevelSetup) {
            bull += 42.0
            candleType = when {
                supportSweepReclaim -> "BULLISH FAILED BREAKDOWN"
                bullishRetest -> "BULLISH BREAKOUT RETEST"
                else -> "BULLISH SUPPORT BOUNCE"
            }
        }
        if (bearishLevelSetup) {
            bear += 42.0
            candleType = when {
                resistanceSweepReject -> "BEARISH FAILED BREAKOUT"
                bearishRetest -> "BEARISH BREAKDOWN RETEST"
                else -> "BEARISH RESISTANCE REJECTION"
            }
        }

        val conflictingLevelSetups = bullishLevelSetup && bearishLevelSetup
        if (conflictingLevelSetups) reasons += "Conflicting support and resistance reactions: WAIT for one side to resolve"

        val buyPct = (100.0 * bull / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val sellPct = (100.0 * bear / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val difference = bull - bear
        val direction = when {
            conflictingLevelSetups -> Direction.WAIT
            bullishLevelSetup -> Direction.CALL
            bearishLevelSetup -> Direction.PUT
            momentumConflict -> Direction.WAIT
            supportRiskZone || resistanceRiskZone -> Direction.WAIT
            strongBullMomentum && difference >= 20.0 -> Direction.CALL
            strongBearMomentum && difference <= -20.0 -> Direction.PUT
            difference >= 30.0 && bull >= 38.0 -> Direction.CALL
            difference <= -30.0 && bear >= 38.0 && !supportRiskZone -> Direction.PUT
            else -> Direction.WAIT
        }
        // Confidence is a rule-strength estimate, not a measured win probability.
        val confidence = when (direction) {
            Direction.CALL -> (if (bullishLevelSetup) 68 + (difference * 0.20).roundToInt() else 52 + (difference * 0.42).roundToInt()).coerceIn(50, 82)
            Direction.PUT -> (52 + abs(difference) * 0.42).roundToInt().coerceIn(50, 82)
            Direction.WAIT -> 0
        }
        if (reasons.isEmpty()) reasons += "No clear candle-side advantage"
        return Signal(direction, confidence, reasons, buyPct, sellPct, candleType, roundEvent)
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
}
