package com.priceaction.ai.capture

import android.graphics.Bitmap
import android.graphics.Color
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.PriceScaleCalibration
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight live monitor used after the initial chart analysis.
 *
 * It does not segment candles or run OCR. It looks only for the blue live-price
 * marker in the right price-axis strip, maps its Y coordinate through the active
 * calibration, and confirms a zone break after two consecutive readings.
 */
internal class FastPriceMonitor {
    enum class Break { NONE, SUPPORT, RESISTANCE }

    data class Reading(
        val price: Double?,
        val markerY: Int?,
        val confirmedBreak: Break
    )

    private var belowSupportCount = 0
    private var aboveResistanceCount = 0

    fun reset() {
        belowSupportCount = 0
        aboveResistanceCount = 0
    }

    fun read(
        bitmap: Bitmap,
        plot: ScreenPlotBounds?,
        calibration: PriceScaleCalibration?,
        levels: PriceLevelSnapshot
    ): Reading {
        val bounds = plot?.takeIf { it.isValid } ?: return Reading(null, null, Break.NONE)
        val scale = calibration?.takeIf { it.isValid }
            ?: return Reading(null, null, Break.NONE)

        // Quotex's live quote tag sits in the price-axis gutter, immediately
        // to the right of the candle plot. Avoid scanning the chart body.
        val left = bounds.right.coerceIn(0, bitmap.width - 1)
        val right = bitmap.width
        if (right - left < 8) return Reading(null, null, Break.NONE)

        val rowCounts = IntArray(bitmap.height)
        val xStep = max(1, (right - left) / 100)
        for (y in bounds.top.coerceAtLeast(0) until bounds.bottom.coerceAtMost(bitmap.height) step 2) {
            var count = 0
            for (x in left until right step xStep) {
                val c = bitmap.getPixel(x, y)
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                if (b > 105 && b > r * 1.35 && b > g * 1.08) count++
            }
            rowCounts[y] = count
        }

        val threshold = max(2, ((right - left) / xStep * 0.055).toInt())
        var bestStart = -1
        var bestEnd = -1
        var bestScore = 0
        var y = bounds.top.coerceAtLeast(0)
        val maxY = bounds.bottom.coerceAtMost(bitmap.height)
        if (y % 2 != 0) y++
        while (y < maxY) {
            if (rowCounts[y] >= threshold) {
                val start = y
                var score = 0
                while (y < maxY && rowCounts[y] >= threshold / 2) {
                    score += rowCounts[y]
                    y += 2
                }
                val end = y - 2
                if (end - start >= 2 && score > bestScore) {
                    bestStart = start
                    bestEnd = end
                    bestScore = score
                }
            } else {
                y += 2
            }
        }

        if (bestStart < 0) return Reading(null, null, Break.NONE)
        val markerY = (bestStart + bestEnd) / 2
        val price = scale.priceAtY(markerY.toDouble())
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: return Reading(null, markerY, Break.NONE)

        // A chart/pair/zoom change can leave a previous scan's zones in memory.
        // Never compare the live quote with levels outside this scan's calibrated range.
        val rangeLow = min(scale.topPrice, scale.bottomPrice)
        val rangeHigh = max(scale.topPrice, scale.bottomPrice)
        fun inActiveRange(zone: com.priceaction.ai.analysis.PriceZone): Boolean =
            zone.centerPrice in rangeLow..rangeHigh
        val support = levels.supportZones.filter(::inActiveRange)
            .minByOrNull { it.distanceFromCurrentPrice }
            ?: levels.supportZone?.takeIf(::inActiveRange)
        val resistance = levels.resistanceZones.filter(::inActiveRange)
            .minByOrNull { it.distanceFromCurrentPrice }
            ?: levels.resistanceZone?.takeIf(::inActiveRange)

        val supportBuffer = max(price * 0.000015, 1e-8)
        val resistanceBuffer = max(price * 0.000015, 1e-8)

        belowSupportCount = if (support != null &&
            price < support.bottomPrice - supportBuffer
        ) belowSupportCount + 1 else 0

        aboveResistanceCount = if (resistance != null &&
            price > resistance.topPrice + resistanceBuffer
        ) aboveResistanceCount + 1 else 0

        val confirmed = when {
            belowSupportCount >= 2 -> Break.SUPPORT
            aboveResistanceCount >= 2 -> Break.RESISTANCE
            else -> Break.NONE
        }
        if (confirmed != Break.NONE) reset()
        return Reading(price, markerY, confirmed)
    }
}
