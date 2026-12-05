package com.priceaction.ai.capture

import android.graphics.Bitmap
import android.graphics.Color
import com.priceaction.ai.Candle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ceil

/**
 * Reconstructs approximate candles from coloured chart pixels.
 * Direction is inferred from the detected candle-body pixels, not the wick pixels.
 */
class ScreenCandleSampler(
    private val leftFraction: Float = 0.04f,
    private val rightFraction: Float = 0.82f,
    private val topFraction: Float = 0.14f,
    private val bottomFraction: Float = 0.78f
) {
    fun sample(bitmap: Bitmap): List<Candle> {
        val left = (bitmap.width * leftFraction).toInt().coerceIn(0, bitmap.width - 1)
        val right = (bitmap.width * rightFraction).toInt().coerceIn(left + 1, bitmap.width)
        val top = (bitmap.height * topFraction).toInt().coerceIn(0, bitmap.height - 1)
        val bottom = (bitmap.height * bottomFraction).toInt().coerceIn(top + 1, bitmap.height)
        val width = right - left
        val hits = IntArray(width)
        val minY = IntArray(width) { bottom }
        val maxY = IntArray(width) { top }

        fun isGreen(color: Int): Boolean {
            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
            return g > r * 1.22 && g > b * 1.12 && g > 75
        }
        fun isRed(color: Int): Boolean {
            val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
            return r > g * 1.28 && r > b * 1.18 && r > 85
        }

        for (x in left until right step 2) {
            val index = x - left
            for (y in top until bottom step 2) {
                val color = bitmap.getPixel(x, y)
                if (isGreen(color) || isRed(color)) {
                    hits[index]++
                    minY[index] = min(minY[index], y)
                    maxY[index] = max(maxY[index], y)
                }
            }
        }

        // Keep narrow candles too: a one-column doji must not disappear just because its body is tiny.
        val active = hits.indices.filter { hits[it] >= 1 }
        if (active.isEmpty()) return emptyList()
        val groups = mutableListOf<IntRange>()
        var start = active.first()
        var last = start
        for (value in active.drop(1)) {
            if (value - last > 4) {
                groups += start..last
                start = value
            }
            last = value
        }
        groups += start..last

        val chartHeight = (bottom - top).toDouble()
        return groups.mapNotNull { group ->
            val columns = group.filter { hits[it] >= 1 }
            if (columns.isEmpty()) return@mapNotNull null
            val highY = columns.minOf { minY[it] }
            val lowY = columns.maxOf { maxY[it] }
            // A 2-pixel candle can still carry valid M1 body/wick information; reject only a flat scan line.
            if (lowY - highY < 2) return@mapNotNull null

            val xStart = left + columns.first()
            val xEnd = left + columns.last()
            val bodyRows = mutableListOf<Triple<Int, Int, Int>>()
            // Require a horizontal body-width cluster so isolated wick pixels are not mistaken for body.
            // A single sampled candle column must be allowed to form a body row too.
            // The old hard minimum of 2 silently discarded all one-column candles.
            val rowThreshold = max(1, ceil(columns.size * 0.30).toInt())
            for (y in highY..lowY step 2) {
                var greenCount = 0
                var redCount = 0
                for (x in xStart..xEnd step 2) {
                    val color = bitmap.getPixel(x, y)
                    if (isGreen(color)) greenCount++ else if (isRed(color)) redCount++
                }
                if (greenCount + redCount >= rowThreshold) {
                    bodyRows += Triple(y, greenCount, redCount)
                }
            }
            if (bodyRows.isEmpty()) return@mapNotNull null

            val greenBodyPixels = bodyRows.sumOf { it.second }
            val redBodyPixels = bodyRows.sumOf { it.third }
            // Equal red/green pixels are common on tiny Doji bodies; retain them as neutral.
            val neutralBody = greenBodyPixels == redBodyPixels
            val bullish = greenBodyPixels > redBodyPixels
            val bodyTop = bodyRows.minOf { it.first }
            val bodyBottom = bodyRows.maxOf { it.first }
            // A one-pixel body is valid for Doji detection.
            val middleBodyY = (bodyTop + bodyBottom) / 2
            val openY = if (neutralBody) middleBodyY else if (bullish) bodyBottom else bodyTop
            val closeY = if (neutralBody) middleBodyY else if (bullish) bodyTop else bodyBottom
            fun price(y: Int) = 2.0 - (y - top) / chartHeight
            val high = price(highY)
            val low = price(lowY)
            val open = price(openY)
            val close = price(closeY)
            runCatching {
                Candle(open, max(high, max(open, close)), min(low, min(open, close)), close)
            }.getOrNull()
        }.takeLast(80)
    }
}
