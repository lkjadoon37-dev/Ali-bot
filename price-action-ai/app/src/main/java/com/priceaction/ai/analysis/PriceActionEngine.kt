package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import com.priceaction.ai.Signal
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Price-only candle reaction engine.
 * Confidence is a capped internal strength score, NOT a statistical win probability.
 */
class PriceActionEngine(
    private val roundStep: Double = 0.005,
    private val roundToleranceFraction: Double = 0.12
) {
    private val contextAnalyzer = PriceActionContextAnalyzer()
    private val candlePatternAnalyzer = CandlePatternAnalyzer()

    fun analyze(
        current: Candle,
        previous: List<Candle>,
        priceScaleCalibrated: Boolean = false,
        intrabar: IntrabarPressureSnapshot? = null
    ): Signal {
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
            if (current.bullish) {
                bull += 42
                candleType = "BULLISH ONE-SIDED MOMENTUM"
                reasons += "Large bullish body with very small wicks"
            } else if (current.bearish) {
                bear += 42
                candleType = "BEARISH ONE-SIDED MOMENTUM"
                reasons += "Large bearish body with very small wicks"
            }
        } else {
            if (current.bullish) bull += 12
            if (current.bearish) bear += 12
        }

        if (closePos >= 0.82) { bull += 18; reasons += "Close near candle high" }
        if (closePos <= 0.18) { bear += 18; reasons += "Close near candle low" }
        if (lowerRatio >= 0.45 && closePos >= 0.60) {
            bull += 24
            candleType = "BULLISH REJECTION"
            reasons += "Long lower wick rejected lower prices"
        }
        if (upperRatio >= 0.45 && closePos <= 0.40) {
            bear += 24
            candleType = "BEARISH REJECTION"
            reasons += "Long upper wick rejected higher prices"
        }

        val prev = previous.lastOrNull()
        var bullishEngulfing = false
        var bearishEngulfing = false
        if (prev != null) {
            bullishEngulfing = current.bullish && prev.bearish &&
                current.open <= prev.close && current.close >= prev.open
            bearishEngulfing = current.bearish && prev.bullish &&
                current.open >= prev.close && current.close <= prev.open
            if (bullishEngulfing) {
                bull += 20
                candleType = "BULLISH ENGULFING"
                reasons += "Bullish body engulfs previous body"
            }
            if (bearishEngulfing) {
                bear += 20
                candleType = "BEARISH ENGULFING"
                reasons += "Bearish body engulfs previous body"
            }
            val avgRange = previous.takeLast(5).map { it.range }.average().takeIf { it > 0.0 } ?: prev.range
            if (current.range > avgRange * 1.35) {
                if (current.bullish) bull += 8 else if (current.bearish) bear += 8
                reasons += "Current range expanded versus recent candles"
            }
        }

        // Measure the actual distance travelled inside the live candle, not just tick count.
        if (intrabar != null && intrabar.totalMoves >= 4) {
            val totalDistance = intrabar.totalUpDistance + intrabar.totalDownDistance
            val upShare = if (totalDistance > 1e-12) {
                intrabar.totalUpDistance / totalDistance
            } else intrabar.upRatio
            when {
                upShare >= 0.68 -> {
                    bull += 12
                    reasons += "Intrabar movement distance favored buyers"
                }
                upShare <= 0.32 -> {
                    bear += 12
                    reasons += "Intrabar movement distance favored sellers"
                }
                else -> reasons += "Intrabar buying and selling pressure was mixed"
            }
        }

        // Explicit short-term trend context. A counter-trend signal needs a structural
        // reversal confirmation; a single opposite-colour candle is not enough.
        val trendWindow = previous.takeLast(6)
        var bullishTrend = false
        var bearishTrend = false
        if (trendWindow.size >= 5) {
            val changes = trendWindow.zipWithNext { a, b -> b.close - a.close }
            val upSteps = changes.count { it > 1e-9 }
            val downSteps = changes.count { it < -1e-9 }
            val averageRange = trendWindow.map { it.range }.average().coerceAtLeast(1e-9)
            val netMove = trendWindow.last().close - trendWindow.first().open
            bullishTrend = upSteps >= 4 && netMove > averageRange * 0.35
            bearishTrend = downSteps >= 4 && netMove < -averageRange * 0.35
            if (bullishTrend) {
                bull += 14
                reasons += "Recent candle closes show bullish pressure"
            }
            if (bearishTrend) {
                bear += 14
                reasons += "Recent candle closes show bearish pressure"
            }
        }

        val swingWindow = previous.takeLast(8)
        if (swingWindow.size >= 3) {
            val priorLow = swingWindow.minOf { it.low }
            val priorHigh = swingWindow.maxOf { it.high }
            val tolerance = (swingWindow.map { it.range }.average() * 0.12).coerceAtLeast(1e-8)
            if (current.low <= priorLow + tolerance && current.bullish && current.closeLocation >= 0.60) {
                bull += 12
                reasons += "Bullish reaction near recent swing low"
            }
            if (current.high >= priorHigh - tolerance && current.bearish && current.closeLocation <= 0.40) {
                bear += 12
                reasons += "Bearish reaction near recent swing high"
            }
        }

        val context = contextAnalyzer.analyze(current, previous)
        bull += context.bull
        bear += context.bear
        reasons += context.reasons

        // Dedicated OHLC pattern recognition. Shape recognition is separate from signal direction.
        val pattern = candlePatternAnalyzer.analyze(current, previous)
        reasons += pattern.reasons
        if (pattern.name != "MIXED") candleType = pattern.name
        if (pattern.bullishConfirmation) bull += 20
        if (pattern.bearishConfirmation) bear += 20

        var roundEvent = "NOT CALIBRATED"
        if (priceScaleCalibrated && roundStep > 0.0) {
            val nearest = (current.close / roundStep).roundToInt() * roundStep
            val distance = if (nearest in current.low..current.high) 0.0 else
                minOf(abs(current.close - nearest), abs(current.high - nearest), abs(current.low - nearest))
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
                    "ROUND NUMBER REJECTION UP" -> { bull += 14; reasons += roundEvent }
                    "ROUND NUMBER REJECTION DOWN" -> { bear += 14; reasons += roundEvent }
                    "ROUND NUMBER BREAK UP" -> { bull += 10; reasons += roundEvent }
                    "ROUND NUMBER BREAK DOWN" -> { bear += 10; reasons += roundEvent }
                }
            }
        }

        val difference = bull - bear
        val rawDirection = when {
            difference >= 24 && bull >= 34 -> Direction.CALL
            difference <= -24 && bear >= 34 -> Direction.PUT
            else -> Direction.WAIT
        }

        val bearishReversalConfirmed = bearishEngulfing ||
            (prev != null && current.bearish && current.close < prev.low)
        val bullishReversalConfirmed = bullishEngulfing ||
            (prev != null && current.bullish && current.close > prev.high)

        // Record every applicable safety reason, even when another guard also forces WAIT.
        if (rawDirection == Direction.PUT && bullishTrend && !bearishReversalConfirmed) {
            reasons += "PUT blocked: bullish trend has no confirmed bearish reversal"
        }
        if (rawDirection == Direction.CALL && bearishTrend && !bullishReversalConfirmed) {
            reasons += "CALL blocked: bearish trend has no confirmed bullish reversal"
        }

        val direction = when {
            pattern.blockDirection -> {
                reasons += "Signal blocked: candle pattern needs a later closed-candle confirmation"
                Direction.WAIT
            }
            rawDirection == Direction.PUT && bullishTrend && !bearishReversalConfirmed -> Direction.WAIT
            rawDirection == Direction.CALL && bearishTrend && !bullishReversalConfirmed -> Direction.WAIT
            else -> rawDirection
        }

        // Do not present a score in the high 80s as if it were a proven win probability.
        val confidence = when (direction) {
            Direction.CALL, Direction.PUT ->
                (50 + abs(difference) * 0.28).roundToInt().coerceIn(50, 75)
            Direction.WAIT -> 0
        }
        val buyPct = (100.0 * bull / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val sellPct = (100.0 * bear / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        if (reasons.isEmpty()) reasons += "No clear candle-side advantage"
        return Signal(direction, confidence, reasons, buyPct, sellPct, candleType, roundEvent)
    }
}
