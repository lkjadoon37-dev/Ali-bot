package com.priceaction.ai.capture

import android.graphics.Bitmap
import android.graphics.Color
import com.priceaction.ai.Candle
import kotlin.math.max
import kotlin.math.min

/**
 * Samples the chart plot area and keeps small as well as large coloured candles.
 * A candle is rejected only when its visible vertical trace is too short to
 * distinguish it from a single-pixel screen artefact.
 */
class ScreenCandleSampler(
    private val leftFraction: Float = 0.04f,
    private val rightFraction: Float = 0.82f,
    private val topFraction: Float = 0.14f,
    private val bottomFraction: Float = 0.78f
) {
    var diagnostics: String = "Scanner starting"
        private set
    @Volatile var plotBounds: ScreenPlotBounds? = null
        private set
    /** Exact screen-space candle centers, kept in the same order as sample() output. */
    @Volatile var candleCentersX: List<Float> = emptyList()
        private set

    /** Clear old geometry before a new pair/zoom analysis so stale bounds are never reused. */
    fun clearPlotBounds() {
        plotBounds = null
    }

    /**
     * Updates the S&R sampling rectangle from OCR-detected price-axis tick geometry.
     * Invalid/partial detections are ignored, preserving the last safe bounds.
     */
    fun updatePlotBounds(left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int) {
        if (width <= 1 || height <= 1) return
        val safeLeft = left.coerceIn(0, width - 2)
        val safeRight = right.coerceIn(safeLeft + 1, width)
        val safeTop = top.coerceIn(0, height - 2)
        val safeBottom = bottom.coerceIn(safeTop + 1, height)
        if (safeRight - safeLeft < width * 0.35 || safeBottom - safeTop < height * 0.20) return
        plotBounds = ScreenPlotBounds(safeLeft, safeTop, safeRight, safeBottom)
    }

    fun sample(bitmap: Bitmap): List<Candle> {
        candleCentersX = emptyList()
        val detected = plotBounds
        val left = (detected?.left ?: (bitmap.width * leftFraction).toInt())
            .coerceIn(0, bitmap.width - 1)
        val right = (detected?.right ?: (bitmap.width * rightFraction).toInt())
            .coerceIn(left + 1, bitmap.width)
        val top = (detected?.top ?: (bitmap.height * topFraction).toInt())
            .coerceIn(0, bitmap.height - 1)
        val bottom = (detected?.bottom ?: (bitmap.height * bottomFraction).toInt())
            .coerceIn(top + 1, bitmap.height)
        val hits = IntArray(right - left)
        val minY = IntArray(right - left) { bottom }
        val maxY = IntArray(right - left) { top }
        val green = IntArray(right - left)
        val red = IntArray(right - left)

        // Detect long coloured horizontal traces first (e.g. dashed timer/reference
        // lines) so they are not interpreted as many candle bodies or wick pixels.
        val rowColorCounts = IntArray(bottom - top)
        for (y in top until bottom step 2) {
            var count = 0
            for (x in left until right step 2) {
                val color = bitmap.getPixel(x, y)
                val r = Color.red(color)
                val g = Color.green(color)
                val b = Color.blue(color)
                if ((g > r * 1.22 && g > b * 1.12 && g > 75) ||
                    (r > g * 1.28 && r > b * 1.18 && r > 85)
                ) count++
            }
            rowColorCounts[y - top] = count
        }
        val horizontalLineThreshold = max(8, (right - left) / 12)

        for (x in left until right step 2) {
            val i = x - left
            for (y in top until bottom step 2) {
                if (rowColorCounts[y - top] >= horizontalLineThreshold) continue
                val color = bitmap.getPixel(x, y)
                val r = Color.red(color)
                val g = Color.green(color)
                val b = Color.blue(color)
                val isGreen = g > r * 1.22 && g > b * 1.12 && g > 75
                val isRed = r > g * 1.28 && r > b * 1.18 && r > 85
                if (isGreen || isRed) {
                    hits[i]++
                    minY[i] = min(minY[i], y)
                    maxY[i] = max(maxY[i], y)
                    if (isGreen) green[i]++ else red[i]++
                }
            }
        }

        // One detected colour pixel is enough to keep a narrow candle column.
        val active = hits.indices.filter { hits[it] >= 1 }
        val greenPixels = green.sum()
        val redPixels = red.sum()
        if (active.isEmpty()) {
            diagnostics =
                "Screen ${bitmap.width}x${bitmap.height} | ROI x:${left}-${right} y:${top}-${bottom} | " +
                    "green:$greenPixels red:$redPixels | active columns:0 | candles:0"
            return emptyList()
        }

        val groups = mutableListOf<List<Int>>()
        var currentGroup = mutableListOf<Int>()
        for (column in active) {
            val previous = currentGroup.lastOrNull()
            if (previous != null && column - previous > 2) {
                groups += currentGroup.toList()
                currentGroup = mutableListOf()
            }
            currentGroup += column
        }
        if (currentGroup.isNotEmpty()) groups += currentGroup.toList()

        var rejectedGroups = 0
        val chartHeight = (bottom - top).toDouble()
        val maxCandleGroupWidth = max(4, ((right - left) * 0.035).toInt())
        val detectedCenters = mutableListOf<Float>()
        val result = groups.mapNotNull { columns ->
            if (columns.isEmpty() || columns.size > maxCandleGroupWidth) {
                // Oversized coloured components are more likely callout badges or
                // UI controls than an individual candle.
                rejectedGroups++
                return@mapNotNull null
            }
            val highY = columns.minOf { minY[it] }
            val lowY = columns.maxOf { maxY[it] }

            // Retain short candle bodies/wicks; ignore only traces under 2 pixels.
            if (lowY - highY < 2) {
                rejectedGroups++
                return@mapNotNull null
            }

            val isBullish = columns.sumOf { green[it] } >= columns.sumOf { red[it] }
            val bodyRows = mutableListOf<Int>()
            val xStart = left + columns.first()
            val xEnd = left + columns.last()
            for (y in highY..lowY step 2) {
                if (rowColorCounts[y - top] >= horizontalLineThreshold) continue
                var coloured = 0
                for (x in xStart..xEnd step 2) {
                    val color = bitmap.getPixel(x, y)
                    val r = Color.red(color)
                    val g = Color.green(color)
                    val b = Color.blue(color)
                    if ((g > r * 1.22 && g > b * 1.12 && g > 75) ||
                        (r > g * 1.28 && r > b * 1.18 && r > 85)
                    ) coloured++
                }
                if (coloured >= max(1, (columns.size * 0.30).toInt())) bodyRows += y
            }

            val bodyTop = bodyRows.minOrNull() ?: highY
            val bodyBottom = bodyRows.maxOrNull() ?: lowY
            val openY = if (isBullish) bodyBottom else bodyTop
            val closeY = if (isBullish) bodyTop else bodyBottom
            fun chartValue(y: Int): Double = 2.0 - (y - top) / chartHeight

            val high = chartValue(highY)
            val low = chartValue(lowY)
            val open = chartValue(openY)
            val close = chartValue(closeY)
            val candle = runCatching {
                Candle(
                    open,
                    max(high, max(open, close)),
                    min(low, min(open, close)),
                    close
                )
            }.getOrNull()
            if (candle != null) detectedCenters += (xStart + xEnd) / 2f
            candle
        }
        val limitedResult = result.takeLast(120)
        candleCentersX = detectedCenters.takeLast(120)

        diagnostics =
            "Screen ${bitmap.width}x${bitmap.height} | ROI x:${left}-${right} y:${top}-${bottom} | " +
                "green:$greenPixels red:$redPixels | active columns:${active.size} | " +
                "groups:${groups.size} | rejected:$rejectedGroups | candles:${result.size} | " +
                "activeX:${left + active.first()}-${left + active.last()} | " +
                "plot:${left},$top-$right,$bottom"
        return limitedResult
    }
}


/** Bitmap-space plot bounds detected from the right-axis OCR geometry. */
data class ScreenPlotBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val isValid: Boolean get() = right > left && bottom > top
}
