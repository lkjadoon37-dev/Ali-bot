package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import com.priceaction.ai.Signal
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure price-action engine. It does not use indicators, SMC, volume or external signals.
 * Inputs are relative OHLC values. Price levels are optional and must be calibrated by the user.
 */
class PriceActionEngine(
    private val roundStep: Double = 0.005,
    private val roundToleranceFraction: Double = 0.12
) {
    fun analyze(current: Candle, previous: List<Candle>, priceScaleCalibrated: Boolean = false, intrabar: IntrabarPressureSnapshot? = null): Signal {
        val reasons = mutableListOf<String>()
        val range = current.range
        val bodyRatio = current.bodyRatio
        val upperRatio = current.upperWick / range
        val lowerRatio = current.lowerWick / range
        val closePos = current.closeLocation

        var bull = 0.0
        var bear = 0.0
        var candleType = "MIXED"

        // One-sided momentum / Marubozu-like candle.
        if (bodyRatio >= 0.78 && upperRatio <= 0.12 && lowerRatio <= 0.12) {
            if (current.bullish) { bull += 42; candleType = "BULLISH ONE-SIDED MOMENTUM"; reasons += "Large bullish body with very small wicks" }
            else if (current.bearish) { bear += 42; candleType = "BEARISH ONE-SIDED MOMENTUM"; reasons += "Large bearish body with very small wicks" }
        } else {
            if (current.bullish) bull += 12
            if (current.bearish) bear += 12
        }

        // Close location and rejection.
        if (closePos >= 0.82) { bull += 18; reasons += "Close near candle high" }
        if (closePos <= 0.18) { bear += 18; reasons += "Close near candle low" }
        if (lowerRatio >= 0.45 && closePos >= 0.60) { bull += 24; candleType = "BULLISH REJECTION"; reasons += "Long lower wick rejected lower prices" }
        if (upperRatio >= 0.45 && closePos <= 0.40) { bear += 24; candleType = "BEARISH REJECTION"; reasons += "Long upper wick rejected higher prices" }

        // Engulfing and range expansion, using only the prior candle.
        val prev = previous.lastOrNull()
        if (prev != null) {
            if (current.bullish && prev.bearish && current.open <= prev.close && current.close >= prev.open) {
                bull += 20; candleType = "BULLISH ENGULFING"; reasons += "Bullish body engulfs previous body"
            }
            if (current.bearish && prev.bullish && current.open >= prev.close && current.close <= prev.open) {
                bear += 20; candleType = "BEARISH ENGULFING"; reasons += "Bearish body engulfs previous body"
            }
            val avgRange = previous.takeLast(5).map { it.range }.average().takeIf { it > 0.0 } ?: prev.range
            if (current.range > avgRange * 1.35) {
                if (current.bullish) bull += 8 else if (current.bearish) bear += 8
                reasons += "Current range expanded versus recent candles"
            }
        }

        // Intrabar pressure is estimated from successive screen-frame prices, never actual volume.
        if (intrabar != null && intrabar.totalMoves >= 4) {
            when {
                intrabar.upRatio >= 0.68 -> { bull += 18; reasons += "Intrabar price updates favored buyers" }
                intrabar.downRatio >= 0.68 -> { bear += 18; reasons += "Intrabar price updates favored sellers" }
                else -> reasons += "Intrabar movement was mixed"
            }
        }
        val swingWindow = previous.takeLast(8)
        if (swingWindow.size >= 3) {
            val priorLow = swingWindow.minOf { it.low }
            val priorHigh = swingWindow.maxOf { it.high }
            val tolerance = (swingWindow.map { it.range }.average() * 0.12).coerceAtLeast(1e-8)
            if (current.low <= priorLow + tolerance && current.bullish && current.closeLocation >= 0.60) {
                bull += 12; reasons += "Bullish reaction near recent swing low"
            }
            if (current.high >= priorHigh - tolerance && current.bearish && current.closeLocation <= 0.40) {
                bear += 12; reasons += "Bearish reaction near recent swing high"
            }
        }

        // Round-number proximity and reaction are only valid with calibrated real prices.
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
                    "ROUND NUMBER REJECTION UP" -> { bull += 14; reasons += roundEvent }
                    "ROUND NUMBER REJECTION DOWN" -> { bear += 14; reasons += roundEvent }
                    "ROUND NUMBER BREAK UP" -> { bull += 10; reasons += roundEvent }
                    "ROUND NUMBER BREAK DOWN" -> { bear += 10; reasons += roundEvent }
                }
            }
        }

        // Pressure is an OHLC-derived estimate, never actual traded volume/order flow.
        val total = (bull + bear).coerceAtLeast(1.0)
        val buyPct = (100.0 * bull / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)
        val sellPct = (100.0 * bear / (bull + bear + 18.0)).roundToInt().coerceIn(0, 100)

        val difference = bull - bear
        val direction = when {
            difference >= 24 && bull >= 34 -> Direction.CALL
            difference <= -24 && bear >= 34 -> Direction.PUT
            else -> Direction.WAIT
        }
        val confidence = when (direction) {
            Direction.CALL -> (54 + difference * 0.55).roundToInt().coerceIn(50, 88)
            Direction.PUT -> (54 + abs(difference) * 0.55).roundToInt().coerceIn(50, 88)
            Direction.WAIT -> 0
        }
        if (reasons.isEmpty()) reasons += "No clear candle-side advantage"
        return Signal(direction, confidence, reasons, buyPct, sellPct, candleType, roundEvent)
    }
}
