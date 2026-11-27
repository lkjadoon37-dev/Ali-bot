package com.example.vision

import android.graphics.Bitmap
import android.graphics.Color
import com.example.model.Candle
import com.example.model.PriceScalePoint
import kotlin.math.abs

data class VisionExtractionResult(
  val candles: List<Candle>,
  val priceIsNormalizedFallback: Boolean,
)

class CandlestickVisionExtractor {

  /**
   * Scans the chart viewport of [bitmap] for bullish (green) and bearish (red) candle structures,
   * extracts high/open/close/low + bottom volume bars, and maps pixel Y to price using [scalePoints].
   * Never throws or hangs if scalePoints are absent; falls back cleanly to normalized price coordinates.
   */
  fun extractCandles(
    bitmap: Bitmap,
    scalePoints: List<PriceScalePoint>,
    fallbackAnchorPrice: Double? = null,
  ): VisionExtractionResult {
    val width = bitmap.width
    val height = bitmap.height
    if (width < 40 || height < 40) {
      return VisionExtractionResult(emptyList(), priceIsNormalizedFallback = true)
    }

    // Define chart ROI (avoid top pair bar, right price scale, and bottom trade controls)
    val leftX = (width * 0.04f).toInt().coerceIn(0, width - 1)
    val rightX = (width * 0.80f).toInt().coerceIn(leftX + 10, width)
    val topY = (height * 0.14f).toInt().coerceIn(0, height - 1)
    val bottomY = (height * 0.78f).toInt().coerceIn(topY + 20, height)
    val volTopY = (height * 0.79f).toInt().coerceIn(bottomY, height)
    val volBottomY = (height * 0.89f).toInt().coerceIn(volTopY, height)

    // Sample column-by-column for green / red candle pixels
    val stepX = maxOf(1, (rightX - leftX) / 260)
    val stepY = maxOf(1, (bottomY - topY) / 220)

    data class ColumnSample(
      val x: Int,
      val bullYs: List<Int>,
      val bearYs: List<Int>,
      val volHeightPx: Int,
    )

    val columns = mutableListOf<ColumnSample>()
    var x = leftX
    while (x < rightX) {
      val bullYs = mutableListOf<Int>()
      val bearYs = mutableListOf<Int>()
      var y = topY
      while (y < bottomY) {
        val pixel = bitmap.getPixel(x, y)
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)

        val isBullGreen = g > 90 && g - r >= 24 && g - b >= 14
        val isBearRed = r > 95 && r - g >= 24 && r - b >= 14

        if (isBullGreen) bullYs.add(y)
        else if (isBearRed) bearYs.add(y)

        y += stepY
      }

      var volPx = 0
      if (volBottomY > volTopY + 4) {
        var vy = volTopY
        while (vy < volBottomY) {
          val pixel = bitmap.getPixel(x, vy)
          val r = Color.red(pixel)
          val g = Color.green(pixel)
          val b = Color.blue(pixel)
          if ((g > 75 && g - r >= 18) || (r > 75 && r - g >= 18) || (b > 110 && b - r >= 25)) {
            volPx += stepY
          }
          vy += stepY
        }
      }

      if (bullYs.size + bearYs.size >= 2) {
        columns.add(ColumnSample(x = x, bullYs = bullYs, bearYs = bearYs, volHeightPx = volPx))
      }
      x += stepX
    }

    if (columns.isEmpty()) {
      return VisionExtractionResult(emptyList(), priceIsNormalizedFallback = true)
    }

    // Group adjacent active columns into candle clusters
    val maxGap = stepX * 3
    val clusters = mutableListOf<MutableList<ColumnSample>>()
    for (col in columns) {
      val currentCluster = clusters.lastOrNull()
      if (currentCluster != null && col.x - currentCluster.last().x <= maxGap) {
        currentCluster.add(col)
      } else {
        clusters.add(mutableListOf(col))
      }
    }

    // Build pixel-to-price mapper
    val mapper = buildPriceMapper(scalePoints, topY.toFloat(), bottomY.toFloat(), fallbackAnchorPrice)
    val candles = mutableListOf<Candle>()

    clusters.forEachIndexed { idx, cluster ->
      val allBull = cluster.flatMap { it.bullYs }
      val allBear = cluster.flatMap { it.bearYs }
      val isBullish = allBull.size >= allBear.size
      val activeYs = if (isBullish) allBull else allBear
      if (activeYs.size < 2) return@forEachIndexed

      val yHighPx = activeYs.minOrNull()!!
      val yLowPx = activeYs.maxOrNull()!!

      // Detect body top/bottom from columns with dense vertical continuity (wider than wick)
      val yCounts = activeYs.groupingBy { it }.eachCount()
      val maxColDensity = yCounts.values.maxOrNull() ?: 1
      val bodyThreshold = if (cluster.size >= 3) maxOf(2, (maxColDensity * 0.55).toInt()) else 1
      val bodyYs = yCounts.filter { it.value >= bodyThreshold }.keys

      val yBodyTopPx = (bodyYs.minOrNull() ?: yHighPx).coerceIn(yHighPx, yLowPx)
      val yBodyBottomPx = (bodyYs.maxOrNull() ?: yLowPx).coerceIn(yBodyTopPx, yLowPx)

      val highPrice = mapper.yToPrice(yHighPx.toFloat())
      val lowPrice = mapper.yToPrice(yLowPx.toFloat())
      val topBodyPrice = mapper.yToPrice(yBodyTopPx.toFloat())
      val bottomBodyPrice = mapper.yToPrice(yBodyBottomPx.toFloat())

      val openPrice = if (isBullish) bottomBodyPrice else topBodyPrice
      val closePrice = if (isBullish) topBodyPrice else bottomBodyPrice

      val avgVolPx = cluster.map { it.volHeightPx }.average()
      val estimatedVolume =
        if (avgVolPx > 2.0) avgVolPx
        else ((highPrice - lowPrice) * 10000.0).coerceAtLeast(1.0)

      candles.add(
        Candle(
          index = idx,
          open = openPrice,
          high = maxOf(highPrice, openPrice, closePrice),
          low = minOf(lowPrice, openPrice, closePrice),
          close = closePrice,
          volume = estimatedVolume,
        )
      )
    }

    return VisionExtractionResult(
      candles = candles,
      priceIsNormalizedFallback = mapper.isNormalizedFallback,
    )
  }

  private data class PriceMapper(
    val slope: Double,
    val intercept: Double,
    val isNormalizedFallback: Boolean,
  ) {
    fun yToPrice(y: Float): Double = (slope * y + intercept).coerceAtLeast(0.0001)
  }

  private fun buildPriceMapper(
    scalePoints: List<PriceScalePoint>,
    topY: Float,
    bottomY: Float,
    fallbackAnchorPrice: Double?,
  ): PriceMapper {
    if (scalePoints.size >= 2) {
      // Simple least-squares linear fit: price = slope * y + intercept
      val n = scalePoints.size.toDouble()
      val sumY = scalePoints.sumOf { it.yPixel.toDouble() }
      val sumP = scalePoints.sumOf { it.price }
      val sumYY = scalePoints.sumOf { it.yPixel.toDouble() * it.yPixel.toDouble() }
      val sumYP = scalePoints.sumOf { it.yPixel.toDouble() * it.price }

      val denom = n * sumYY - sumY * sumY
      if (abs(denom) > 1e-6) {
        val slope = (n * sumYP - sumY * sumP) / denom
        val intercept = (sumP - slope * sumY) / n
        if (slope < 0.0) { // Higher Y on screen must correspond to lower price
          return PriceMapper(slope = slope, intercept = intercept, isNormalizedFallback = false)
        }
      }
    }

    // Normalized fallback when OCR did not detect >= 2 price scale labels
    val anchor = fallbackAnchorPrice ?: 1.0850
    val syntheticSpan = anchor * 0.0040
    val ySpan = (bottomY - topY).coerceAtLeast(100f).toDouble()
    val slope = -syntheticSpan / ySpan
    val intercept = (anchor + syntheticSpan * 0.5) - slope * topY
    return PriceMapper(slope = slope, intercept = intercept, isNormalizedFallback = true)
  }
}
