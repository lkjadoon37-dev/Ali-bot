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
        val reversalPatterns = setOf("BULLISH ENGULFING","BEARISH ENGULFING","HAMMER","HANGING MAN","INVERTED HAMMER","SHOOTING STAR","BULLISH HARAMI","BEARISH HARAMI","PIERCING LINE","DARK CLOUD COVER","TWEEZER BOTTOM","TWEEZER TOP","MORNING STAR","EVENING STAR","OUTSIDE BAR")
        patterns.filterNot{it.name in reversalPatterns}.forEach{p->
            if(p.side>0)bull+=p.weight else if(p.side<0)bear+=p.weight
            reasons+="${p.name}: ${p.note}"
            if(p.weight>=18.0||candleType=="MIXED")candleType=p.name
        }
        val hasUnconfirmedReversal=patterns.any{it.name in reversalPatterns}
        patterns.filter{it.name in reversalPatterns}.forEach{reasons+="${it.name}: detected; waiting for the NEXT fully closed candle to confirm reversal"}
        val patternCandle=previous.lastOrNull()
        if(patternCandle!=null&&previous.size>=2){
            val found=detectPatterns(patternCandle,previous.dropLast(1),trendUp,trendDown)
            if(found.any{it.name=="BULLISH ENGULFING"}&&current.bullish&&current.close>patternCandle.high){
                bull+=28.0;reasons+="Bullish engulfing confirmed by next closed candle above pattern high";candleType="CONFIRMED BULLISH ENGULFING"
            }
            if(found.any{it.name=="BEARISH ENGULFING"}&&current.bearish&&current.close<patternCandle.low){
                bear+=28.0;reasons+="Bearish engulfing confirmed by next closed candle below pattern low";candleType="CONFIRMED BEARISH ENGULFING"
            }
            val otherBullishReversal=found.any{it.name in reversalPatterns&&it.side>0&&it.name!="BULLISH ENGULFING"}
            val otherBearishReversal=found.any{it.name in reversalPatterns&&it.side<0&&it.name!="BEARISH ENGULFING"}
            if(otherBullishReversal&&current.bullish&&current.close>patternCandle.high){
                bull+=22.0;reasons+="Bullish reversal pattern confirmed by next closed candle above pattern high";candleType="CONFIRMED BULLISH REVERSAL"
            }
            if(otherBearishReversal&&current.bearish&&current.close<patternCandle.low){
                bear+=22.0;reasons+="Bearish reversal pattern confirmed by next closed candle below pattern low";candleType="CONFIRMED BEARISH REVERSAL"
            }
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

        // Strong swing levels from up to 80 closed candles.
        val levels=PriceLevelAnalyzer().analyze(previous+current)
        val supportNear=levels.supportNear&&!levels.supportBreakConfirmed
        val resistanceNear=levels.resistanceNear&&!levels.resistanceBreakConfirmed
        val bullishLevelSetup=levels.supportRejection
        val bearishLevelSetup=levels.resistanceRejection
        val supportRiskZone=supportNear&&!bullishLevelSetup
        val resistanceRiskZone=resistanceNear&&!bearishLevelSetup
        if(levels.supportPrice!=null&&priceScaleCalibrated)reasons+="Support ${"%.6f".format(java.util.Locale.US,levels.supportPrice)} • strength ${levels.supportStrength}/100 • ${levels.supportTouches} swing tests" else if(levels.supportPrice!=null)reasons+="Support zone detected in chart-relative coordinates; calibrate price scale to show exact price"
        if(levels.resistancePrice!=null&&priceScaleCalibrated)reasons+="Resistance ${"%.6f".format(java.util.Locale.US,levels.resistancePrice)} • strength ${levels.resistanceStrength}/100 • ${levels.resistanceTouches} swing tests" else if(levels.resistancePrice!=null)reasons+="Resistance zone detected in chart-relative coordinates; calibrate price scale to show exact price"
        if(levels.supportNear)reasons+="SUPPORT WARNING: avoid PUT until a confirmed close breaks support"
        if(levels.resistanceNear)reasons+="RESISTANCE WARNING: avoid CALL until a confirmed close breaks resistance"
        if(levels.supportRejection){bull+=42.0;reasons+="Confirmed bullish rejection from repeated support";candleType="BULLISH SUPPORT REJECTION"}
        if(levels.resistanceRejection){bear+=42.0;reasons+="Confirmed bearish rejection from repeated resistance";candleType="BEARISH RESISTANCE REJECTION"}
        if(levels.supportBreakConfirmed)reasons+="Support break confirmed by two consecutive closed candles"
        if(levels.resistanceBreakConfirmed)reasons+="Resistance break confirmed by two consecutive closed candles"
        val conflictingLevelSetups=bullishLevelSetup&&bearishLevelSetup
        if(conflictingLevelSetups)reasons+="Conflicting support/resistance reactions: WAIT"

        val buyPct = (100.0 * bull / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val sellPct = (100.0 * bear / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val difference = bull - bear
        val direction = when {
            conflictingLevelSetups -> Direction.WAIT
            bullishLevelSetup -> Direction.CALL
            bearishLevelSetup -> Direction.PUT
            hasUnconfirmedReversal -> Direction.WAIT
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
