package com.priceaction.ai.analysis

import com.priceaction.ai.Candle

data class AxisPricePoint(val y: Double, val price: Double)

data class PriceScaleCalibration(
    val topPrice: Double,
    val bottomPrice: Double,
    val roundStep: Double
) {
    val isValid: Boolean
        get() = topPrice > bottomPrice && bottomPrice > 0.0 && roundStep > 0.0

    fun toRealPrice(c: Candle): Candle {
        require(isValid)
        fun map(v: Double) = bottomPrice + (v - 1.0) * (topPrice - bottomPrice)
        val o = map(c.open)
        val h = map(c.high)
        val l = map(c.low)
        val close = map(c.close)
        return Candle(o, maxOf(h, o, close), minOf(l, o, close), close, c.startTimeMillis)
    }

    companion object {
        /**
         * Fits a linear price-vs-screen-Y mapping from at least two OCR-read
         * right-axis labels, then extrapolates the fitted line to chart bounds.
         * Screen Y increases downward, so valid chart prices must decrease as Y rises.
         */
        fun fromAxisLabels(
            points: List<AxisPricePoint>,
            chartTopY: Double,
            chartBottomY: Double,
            roundStep: Double
        ): PriceScaleCalibration? {
            val usable = points.filter { it.y.isFinite() && it.price.isFinite() && it.price > 0.0 }
                .distinctBy { it.y }
            if (usable.size < 2 || chartBottomY <= chartTopY || roundStep <= 0.0) return null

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
            return PriceScaleCalibration(top, bottom, roundStep).takeIf { it.isValid }
        }
    }
}
