package com.example.analysis

import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.TrendDirection
import kotlin.math.abs

/**
 * Multi-candle pattern recognition for the original Quotex screen-scanner app.
 * Patterns are contextual evidence; they do not guarantee the next candle direction.
 */
object CandlestickPatternEngine {

    fun detect(candles: List<Candle>): CandlestickPattern {
        if (candles.isEmpty()) return CandlestickPattern.NEUTRAL
        val c = candles.last()
        val p = candles.getOrNull(candles.lastIndex - 1)
        val p2 = candles.getOrNull(candles.lastIndex - 2)
        val p3 = candles.getOrNull(candles.lastIndex - 3)
        val history = candles.dropLast(1).takeLast(5)
        val upTrend = history.size >= 3 && history.zipWithNext().count { (a, b) -> b.close > a.close } >= 2
        val downTrend = history.size >= 3 && history.zipWithNext().count { (a, b) -> b.close < a.close } >= 2
        val range = c.totalRange
        val body = c.bodySize
        val upper = c.upperWick
        val lower = c.lowerWick
        val bodyTop = maxOf(c.open, c.close)
        val bodyBottom = minOf(c.open, c.close)

        // Three-candle reversal patterns have priority over single-candle labels.
        if (p2 != null && p != null && downTrend &&
            p2.isBearish && p2.bodyRatio >= 0.45 &&
            p.bodyRatio <= 0.30 &&
            c.isBullish && c.close >= (p2.open + p2.close) / 2.0
        ) return CandlestickPattern.MORNING_STAR

        if (p2 != null && p != null && upTrend &&
            p2.isBullish && p2.bodyRatio >= 0.45 &&
            p.bodyRatio <= 0.30 &&
            !c.isBullish && c.close <= (p2.open + p2.close) / 2.0
        ) return CandlestickPattern.EVENING_STAR

        if (p2 != null && p != null &&
            p2.isBullish && p.isBullish && c.isBullish &&
            p2.bodyRatio >= 0.50 && p.bodyRatio >= 0.45 && c.bodyRatio >= 0.45 &&
            p.close > p2.close && c.close > p.close &&
            p.open in p2.open..p2.close && c.open in p.open..p.close
        ) return CandlestickPattern.THREE_WHITE_SOLDIERS

        if (p2 != null && p != null &&
            !p2.isBullish && !p.isBullish && !c.isBullish &&
            p2.bodyRatio >= 0.50 && p.bodyRatio >= 0.45 && c.bodyRatio >= 0.45 &&
            p.close < p2.close && c.close < p.close &&
            p.open in p2.close..p2.open && c.open in p.close..p.open
        ) return CandlestickPattern.THREE_BLACK_CROWS

        // Continuation patterns: strong trend candle, three small counter candles, then resumption.
        if (candles.size >= 5) {
            val a = candles[candles.lastIndex - 4]
            val b = candles[candles.lastIndex - 3]
            val d = candles[candles.lastIndex - 2]
            val e = candles[candles.lastIndex - 1]
            if (a.isBullish && a.bodyRatio >= 0.55 && e.isBullish && e.close > a.close &&
                listOf(b, d, e).take(2).all { it.low >= a.low && it.high <= a.high } &&
                !b.isBullish && !d.isBullish
            ) return CandlestickPattern.RISING_THREE_METHODS
            if (!a.isBullish && a.bodyRatio >= 0.55 && !e.isBullish && e.close < a.close &&
                listOf(b, d, e).take(2).all { it.low >= a.low && it.high <= a.high } &&
                b.isBullish && d.isBullish
            ) return CandlestickPattern.FALLING_THREE_METHODS
        }

        // Two-candle patterns.
        if (p != null) {
            if (!p.isBullish && c.isBullish &&
                c.open <= p.close && c.close >= p.open &&
                c.bodySize >= p.bodySize * 0.90
            ) return CandlestickPattern.BULLISH_ENGULFING

            if (p.isBullish && !c.isBullish &&
                c.open >= p.close && c.close <= p.open &&
                c.bodySize >= p.bodySize * 0.90
            ) return CandlestickPattern.BEARISH_ENGULFING

            if (!p.isBullish && c.isBullish &&
                c.open >= p.close && c.close <= p.open &&
                c.bodySize < p.bodySize * 0.75
            ) return CandlestickPattern.BULLISH_HARAMI

            if (p.isBullish && !c.isBullish &&
                c.open <= p.close && c.close >= p.open &&
                c.bodySize < p.bodySize * 0.75
            ) return CandlestickPattern.BEARISH_HARAMI

            if (!p.isBullish && c.isBullish &&
                c.open < p.low + p.totalRange * 0.25 &&
                c.close > (p.open + p.close) / 2.0 &&
                c.close < p.open
            ) return CandlestickPattern.PIERCING_LINE

            if (p.isBullish && !c.isBullish &&
                c.open > p.high - p.totalRange * 0.25 &&
                c.close < (p.open + p.close) / 2.0 &&
                c.close > p.open
            ) return CandlestickPattern.DARK_CLOUD_COVER

            if (c.high < p.high && c.low > p.low) return CandlestickPattern.INSIDE_BAR
            if (c.high > p.high && c.low < p.low) return CandlestickPattern.OUTSIDE_BAR

            val tolerance = maxOf(p.totalRange, c.totalRange) * 0.12
            if (abs(c.low - p.low) <= tolerance && !p.isBullish && c.isBullish)
                return CandlestickPattern.TWEEZER_BOTTOM
            if (abs(c.high - p.high) <= tolerance && p.isBullish && !c.isBullish)
                return CandlestickPattern.TWEEZER_TOP
        }

        // Wick rejection patterns are checked before doji so a pin bar is not hidden by its small body.
        if (body <= range * 0.32 && lower >= body * 1.8 && upper <= range * 0.18) {
            return if (downTrend) CandlestickPattern.HAMMER else if (upTrend) CandlestickPattern.HANGING_MAN else CandlestickPattern.HAMMER
        }
        if (body <= range * 0.32 && upper >= body * 1.8 && lower <= range * 0.18) {
            return if (upTrend) CandlestickPattern.SHOOTING_STAR else if (downTrend) CandlestickPattern.INVERTED_HAMMER else CandlestickPattern.SHOOTING_STAR
        }

        if (bodyRatioSafe(body, range) <= 0.14) {
            return when {
                lower >= range * 0.60 && upper <= range * 0.12 -> CandlestickPattern.DRAGONFLY_DOJI
                upper >= range * 0.60 && lower <= range * 0.12 -> CandlestickPattern.GRAVESTONE_DOJI
                upper >= range * 0.30 && lower >= range * 0.30 -> CandlestickPattern.LONG_LEGGED_DOJI
                else -> CandlestickPattern.DOJI_INDECISION
            }
        }

        if (bodyRatioSafe(body, range) >= 0.78 && upper <= range * 0.12 && lower <= range * 0.12)
            return if (c.isBullish) CandlestickPattern.BULLISH_MOMENTUM else CandlestickPattern.BEARISH_MOMENTUM

        return CandlestickPattern.NEUTRAL
    }

    private fun bodyRatioSafe(body: Double, range: Double): Double =
        body / range.coerceAtLeast(1e-9)
}
