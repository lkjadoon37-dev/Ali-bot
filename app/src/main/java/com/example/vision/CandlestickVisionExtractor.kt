
package com.example.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.example.model.Candle
import com.example.model.PriceScalePoint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class VisionExtractionResult(
    val candles: List<Candle>,
    val priceIsNormalizedFallback: Boolean,
)

class CandlestickVisionExtractor {

    private data class ColumnSample(
        val x: Int,
        val bullYs: List<Int>,
        val bearYs: List<Int>,
        val volHeightPx: Int
    )

    private data class PriceMapper(
        val slope: Double,
        val intercept: Double
    ) {
        fun yToPrice(y: Float): Double {
            return slope * y + intercept
        }
    }

    fun extractCandles(
        bitmap: Bitmap,
        scalePoints: List<PriceScalePoint>,
        @Suppress("UNUSED_PARAMETER")
        fallbackAnchorPrice: Double? = null
    ): VisionExtractionResult {

        fun noReliableCandles() =
            VisionExtractionResult(
                candles = emptyList(),
                priceIsNormalizedFallback = true
            )

        if (bitmap.isRecycled) return noReliableCandles()

        val width = bitmap.width
        val height = bitmap.height

        if (width < 40 || height < 40) {
            return noReliableCandles()
        }

        // Chart region
        val leftX = (width * 0.04f).toInt().coerceIn(0, width - 1)
        val rightX = (width * 0.80f).toInt().coerceIn(leftX + 10, width)

        val topY = (height * 0.14f).toInt().coerceIn(0, height - 1)
        val bottomY = (height * 0.78f).toInt().coerceIn(topY + 20, height)

        val volTopY = (height * 0.79f).toInt().coerceIn(bottomY, height)
        val volBottomY = (height * 0.89f).toInt().coerceIn(volTopY, height)

        val chartHeight = bottomY - topY

        if (chartHeight < 20 || rightX <= leftX) {
            return noReliableCandles()
        }

        // A real price mapper is mandatory.
        // Never manufacture prices from an old or guessed anchor.
        val mapper = buildPriceMapper(
            scalePoints = scalePoints,
            topY = topY.toFloat(),
            bottomY = bottomY.toFloat()
        ) ?: return noReliableCandles()

        val columns = mutableListOf<ColumnSample>()

        for (x in leftX until rightX) {

            val bullYs = mutableListOf<Int>()
            val bearYs = mutableListOf<Int>()

            for (y in topY until bottomY) {

                val pixel = bitmap.getPixel(x, y)

                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)

                val maxChannel = max(r, max(g, b))
                val minChannel = min(r, min(g, b))
                val saturation = maxChannel - minChannel

                val isBull =
                    g > 100 &&
                    g - r >= 35 &&
                    g - b >= 20 &&
                    saturation >= 45

                val isBear =
                    r > 110 &&
                    r - g >= 35 &&
                    r - b >= 20 &&
                    saturation >= 45

                if (isBull) {
                    bullYs.add(y)
                } else if (isBear) {
                    bearYs.add(y)
                }
            }

            var volumePixels = 0

            if (volBottomY > volTopY) {
                for (vy in volTopY until volBottomY) {

                    val pixel = bitmap.getPixel(x, vy)

                    val r = Color.red(pixel)
                    val g = Color.green(pixel)

                    val greenVolume =
                        g > 90 && g - r >= 25

                    val redVolume =
                        r > 90 && r - g >= 25

                    if (greenVolume || redVolume) {
                        volumePixels++
                    }
                }
            }

            if (bullYs.size + bearYs.size >= 2) {
                columns.add(
                    ColumnSample(
                        x = x,
                        bullYs = bullYs,
                        bearYs = bearYs,
                        volHeightPx = volumePixels
                    )
                )
            }
        }

        if (columns.isEmpty()) {
            return noReliableCandles()
        }

        // Group adjacent colored columns.
        val clusters = mutableListOf<MutableList<ColumnSample>>()
        val maxGap = 2

        for (column in columns) {

            val current = clusters.lastOrNull()

            if (
                current != null &&
                column.x - current.last().x <= maxGap + 1
            ) {
                current.add(column)
            } else {
                clusters.add(mutableListOf(column))
            }
        }

        val candles = mutableListOf<Candle>()
        val maxCandleWidth = max(12, (width * 0.06f).toInt())

        clusters.forEach { cluster ->

            if (cluster.size < 2) return@forEach

            val clusterWidth =
                cluster.last().x - cluster.first().x + 1

            if (clusterWidth > maxCandleWidth) {
                return@forEach
            }

            val bullPixels = cluster.flatMap { it.bullYs }
            val bearPixels = cluster.flatMap { it.bearYs }

            val isBullish = bullPixels.size >= bearPixels.size

            val activeYs =
                if (isBullish) bullPixels else bearPixels

            if (activeYs.size < 3) return@forEach

            val yHigh = activeYs.minOrNull() ?: return@forEach
            val yLow = activeYs.maxOrNull() ?: return@forEach

            val verticalSpan = yLow - yHigh

            if (verticalSpan > chartHeight * 0.70f) {
                return@forEach
            }

            if (verticalSpan < 2) {
                return@forEach
            }

            // Find dense horizontal candle body.
            val yCounts = activeYs.groupingBy { it }.eachCount()

            val bodyThreshold = max(
                2,
                ceil(cluster.size * 0.35).toInt()
            )

            val bodyYs = yCounts
                .filter { it.value >= bodyThreshold }
                .keys

            if (bodyYs.size < 2) {
                return@forEach
            }

            val bodyTop = bodyYs.minOrNull() ?: return@forEach
            val bodyBottom = bodyYs.maxOrNull() ?: return@forEach

            if (bodyBottom <= bodyTop) {
                return@forEach
            }

            // Convert screen coordinates using real scale labels.
            val highPrice = mapper.yToPrice(yHigh.toFloat())
            val lowPrice = mapper.yToPrice(yLow.toFloat())
            val bodyTopPrice = mapper.yToPrice(bodyTop.toFloat())
            val bodyBottomPrice = mapper.yToPrice(bodyBottom.toFloat())

            val openPrice =
                if (isBullish) bodyBottomPrice else bodyTopPrice

            val closePrice =
                if (isBullish) bodyTopPrice else bodyBottomPrice

            val values = listOf(
                highPrice,
                lowPrice,
                openPrice,
                closePrice
            )

            if (values.any { !it.isFinite() || it <= 0.0 }) {
                return@forEach
            }

            val high = max(
                highPrice,
                max(openPrice, closePrice)
            )

            val low = min(
                lowPrice,
                min(openPrice, closePrice)
            )

            if (high <= low) {
                return@forEach
            }

            val averageVolume =
                cluster.map { it.volHeightPx }.average()

            // Volume is only a pixel-based estimate.
            // Do not invent volume from price movement.
            val estimatedVolume =
                if (averageVolume.isFinite() && averageVolume > 0.0) {
                    averageVolume
                } else {
                    1.0
                }

            candles.add(
                Candle(
                    index = candles.size,
                    open = openPrice,
                    high = high,
                    low = low,
                    close = closePrice,
                    volume = estimatedVolume
                )
            )
        }

        if (candles.isEmpty()) {
            return noReliableCandles()
        }

        return VisionExtractionResult(
            candles = candles,
            priceIsNormalizedFallback = false
        )
    }

    private fun buildPriceMapper(
        scalePoints: List<PriceScalePoint>,
        topY: Float,
        bottomY: Float
    ): PriceMapper? {

        val validPoints = scalePoints
            .filter {
                it.price.isFinite() &&
                it.yPixel.isFinite() &&
                it.price > 0.0 &&
                it.yPixel >= topY - 100f &&
                it.yPixel <= bottomY + 100f
            }
            .sortedBy { it.yPixel }
            .distinctBy { it.yPixel.toInt() }

        // At least two separate real price labels are required.
        if (validPoints.size < 2) {
            return null
        }

        val minY = validPoints.minOf { it.yPixel }
        val maxY = validPoints.maxOf { it.yPixel }

        val minPrice = validPoints.minOf { it.price }
        val maxPrice = validPoints.maxOf { it.price }

        if (maxY - minY < 10f || maxPrice <= minPrice) {
            return null
        }

        val n = validPoints.size.toDouble()

        val sumY = validPoints.sumOf {
            it.yPixel.toDouble()
        }

        val sumP = validPoints.sumOf {
            it.price
        }

        val sumYY = validPoints.sumOf {
            it.yPixel.toDouble() * it.yPixel.toDouble()
        }

        val sumYP = validPoints.sumOf {
            it.yPixel.toDouble() * it.price
        }

        val denominator = n * sumYY - sumY * sumY

        if (!denominator.isFinite() || abs(denominator) < 1e-6) {
            return null
        }

        val slope =
            (n * sumYP - sumY * sumP) / denominator

        val intercept =
            (sumP - slope * sumY) / n

        // On a normal price axis, lower screen Y means higher price.
        if (
            !slope.isFinite() ||
            !intercept.isFinite() ||
            slope >= 0.0
        ) {
            return null
        }

        val topPrice = slope * topY + intercept
        val bottomPrice = slope * bottomY + intercept

        if (
            !topPrice.isFinite() ||
            !bottomPrice.isFinite() ||
            topPrice <= 0.0 ||
            bottomPrice <= 0.0 ||
            topPrice <= bottomPrice
        ) {
            return null
        }

        return PriceMapper(
            slope = slope,
            intercept = intercept
        )
    }
}
