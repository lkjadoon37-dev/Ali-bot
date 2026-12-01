package com.priceaction.ai.capture

import android.graphics.Bitmap
import com.priceaction.ai.Candle
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight screen sampler for common green/red candle themes.
 * It estimates relative OHLC from colored pixels; it does NOT infer real price without scale calibration.
 * Chart crop is configurable because Quotex layouts and phone resolutions differ.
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
        val hits = IntArray(right - left)
        val minY = IntArray(right - left) { bottom }
        val maxY = IntArray(right - left) { top }
        val bull = IntArray(right - left)
        val bear = IntArray(right - left)

        for (x in left until right step 2) {
            val index = x - left
            for (y in top until bottom step 2) {
                val c = bitmap.getPixel(x, y)
                val r = android.graphics.Color.red(c)
                val g = android.graphics.Color.green(c)
                val b = android.graphics.Color.blue(c)
                val isGreen = g > r * 1.22 && g > b * 1.12 && g > 75
                val isRed = r > g * 1.28 && r > b * 1.18 && r > 85
                if (isGreen || isRed) {
                    hits[index]++
                    minY[index] = min(minY[index], y)
                    maxY[index] = max(maxY[index], y)
                    if (isGreen) bull[index]++ else bear[index]++
                }
            }
        }

        val active = hits.indices.filter { hits[it] >= 2 }
        if (active.isEmpty()) return emptyList()
        val groups = mutableListOf<IntRange>()
        var start = active.first()
        var last = start
        for (v in active.drop(1)) {
            if (v - last > 4) { groups += start..last; start = v }
            last = v
        }
        groups += start..last

        val candles = groups.mapNotNull { group ->
            val xs = group.filter { hits[it] >= 2 }
            if (xs.size < 1) return@mapNotNull null
            val hi = xs.minOf { minY[it] }.toDouble()
            val lo = xs.maxOf { maxY[it] }.toDouble()
            if (lo - hi < 4) return@mapNotNull null
            val greenCount = xs.sumOf { bull[it] }
            val redCount = xs.sumOf { bear[it] }
            val isBull = greenCount >= redCount
            val open = if (isBull) lo else hi
            val close = if (isBull) hi else lo
            // Normalize chart Y into a stable relative price interval; not a real quote.
            val high = 2.0 - (hi - top) / (bottom - top).toDouble()
            val low = 2.0 - (lo - top) / (bottom - top).toDouble()
            val o = 2.0 - (open - top) / (bottom - top).toDouble()
            val c = 2.0 - (close - top) / (bottom - top).toDouble()
            runCatching { Candle(o, max(high, max(o,c)), min(low, min(o,c)), c) }.getOrNull()
        }
        return candles.takeLast(80)
    }
}
