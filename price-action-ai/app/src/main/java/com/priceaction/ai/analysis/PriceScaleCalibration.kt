package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs

data class AxisPricePoint(val y: Double, val price: Double)

/**
 * Price scale fitted from real OCR tick coordinates. Candle conversion and
 * overlay mapping share the same piecewise tick interpolation whenever ticks
 * are available, preventing candle/overlay drift on uneven OCR measurements.
 */
data class PriceScaleCalibration(
    val topPrice: Double,
    val bottomPrice: Double,
    val roundStep: Double,
    val axisPoints: List<AxisPricePoint> = emptyList(),
    val chartTopY: Double? = null,
    val chartBottomY: Double? = null
) {
    val isValid: Boolean
        get() = topPrice.isFinite() && bottomPrice.isFinite() &&
            topPrice > bottomPrice && bottomPrice > 0.0 &&
            roundStep.isFinite() && roundStep > 0.0

    /** Maps a bitmap/view Y coordinate to price using piecewise tick interpolation. */
    fun priceAtY(y: Double): Double? {
        if (!isValid || !y.isFinite()) return null
        val ticks = validTicks()
        if (ticks.size >= 2) return interpolate(
            value = y,
            points = ticks.map { it.y to it.price }
        )
        val topY = chartTopY
        val bottomY = chartBottomY
        if (topY == null || bottomY == null || !topY.isFinite() ||
            !bottomY.isFinite() || bottomY <= topY
        ) return null
        return (topPrice + (y - topY) / (bottomY - topY) *
            (bottomPrice - topPrice)).takeIf { it.isFinite() }
    }

    /** Inverse of [priceAtY], using the same tick segments and fallback bounds. */
    fun yAtPrice(price: Double): Double? {
        if (!isValid || !price.isFinite()) return null
        val ticks = validTicks()
        if (ticks.size >= 2) {
            val mapped = interpolate(
                value = price,
                points = ticks.map { it.price to it.y }
            )
            return mapped?.takeIf { it.isFinite() }
        }
        val topY = chartTopY
        val bottomY = chartBottomY
        if (topY == null || bottomY == null || !topY.isFinite() ||
            !bottomY.isFinite() || bottomY <= topY
        ) return null
        return (topY + (topPrice - price) / (topPrice - bottomPrice) *
            (bottomY - topY)).takeIf { it.isFinite() }
    }

    fun toRealPrice(c: Candle): Candle {
        require(isValid)
        // Screen candles are normalized to 1..2. Convert that normalized
        // coordinate back to bitmap Y, then use the exact same OCR tick mapping
        // that the overlay uses. Keep the previous linear conversion as fallback.
        val linearMap: (Double) -> Double = { value ->
            bottomPrice + (value - 1.0) * (topPrice - bottomPrice)
        }
        val topY = chartTopY
        val bottomY = chartBottomY
        fun map(value: Double): Double {
            if (validTicks().size >= 2 && topY != null && bottomY != null &&
                topY.isFinite() && bottomY.isFinite() && bottomY > topY
            ) {
                val y = topY + (2.0 - value) * (bottomY - topY)
                return priceAtY(y) ?: linearMap(value)
            }
            return linearMap(value)
        }
        val o = map(c.open)
        val h = map(c.high)
        val l = map(c.low)
        val close = map(c.close)
        return Candle(o, maxOf(h, o, close), minOf(l, o, close), close, c.startTimeMillis)
    }

    private fun validTicks(): List<AxisPricePoint> =
        axisPoints.asSequence()
            .filter { it.y.isFinite() && it.price.isFinite() && it.price > 0.0 }
            .sortedBy { it.y }
            .distinctBy { it.y }
            .toList()

    private fun interpolate(value: Double, points: List<Pair<Double, Double>>): Double? {
        if (points.size < 2 || !value.isFinite()) return null
        val sorted = points.sortedBy { it.first }
        val upperIndex = sorted.indexOfFirst { it.first >= value }
        val pair = when {
            upperIndex < 0 -> sorted[sorted.lastIndex - 1] to sorted.last()
            upperIndex == 0 -> sorted[0] to sorted[1]
            else -> sorted[upperIndex - 1] to sorted[upperIndex]
        }
        val dx = pair.second.first - pair.first.first
        if (!dx.isFinite() || abs(dx) < 1e-12) return null
        val result = pair.first.second +
            (value - pair.first.first) / dx * (pair.second.second - pair.first.second)
        return result.takeIf { it.isFinite() }
    }

    companion object {
        /**
         * Fits a linear fallback from at least two OCR ticks, while retaining the
         * original tick coordinates for piecewise interpolation across scale changes.
         */
        fun fromAxisLabels(
            points: List<AxisPricePoint>,
            chartTopY: Double,
            chartBottomY: Double,
            roundStep: Double
        ): PriceScaleCalibration? {
            val usable = points.filter {
                it.y.isFinite() && it.price.isFinite() && it.price > 0.0
            }.distinctBy { it.y }.sortedBy { it.y }
            if (usable.size < 2 || !chartTopY.isFinite() || !chartBottomY.isFinite() ||
                chartBottomY <= chartTopY || !roundStep.isFinite() || roundStep <= 0.0
            ) return null
            // On a normal price axis, lower screen positions must have lower prices.
            // Reject OCR mixes (e.g. a quote badge/time fragment parsed as a tick)
            // instead of fitting a plausible-looking but wrong calibration.
            val ordered = usable.sortedBy { it.y }
            if (!ordered.zipWithNext().all { (a, b) -> b.price < a.price }) return null

            val meanY = usable.map { it.y }.average()
            val meanPrice = usable.map { it.price }.average()
            val variance = usable.sumOf { (it.y - meanY) * (it.y - meanY) }
            if (variance <= 0.0) return null
            val covariance = usable.sumOf { (it.y - meanY) * (it.price - meanPrice) }
            val slope = covariance / variance
            if (!slope.isFinite() || slope >= 0.0) return null
            val intercept = meanPrice - slope * meanY
            val top = intercept + slope * chartTopY
            val bottom = intercept + slope * chartBottomY
            return PriceScaleCalibration(
                topPrice = top,
                bottomPrice = bottom,
                roundStep = roundStep,
                axisPoints = usable,
                chartTopY = chartTopY,
                chartBottomY = chartBottomY
            ).takeIf { it.isValid }
        }
    }
}
