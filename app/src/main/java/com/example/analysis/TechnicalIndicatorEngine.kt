
package com.example.analysis

import com.example.model.BollingerBands
import com.example.model.Candle
import com.example.model.IndicatorSnapshot
import kotlin.math.abs
import kotlin.math.sqrt

object TechnicalIndicatorEngine {

  private fun isValid(value: Double): Boolean =
    value.isFinite()

  fun computeEmaSeries(
    values: List<Double>,
    period: Int,
  ): List<Double> {
    if (values.isEmpty()) return emptyList()
    if (period <= 1) return values.map {
      if (isValid(it)) it else 0.0
    }

    val safeValues = values.map {
      if (isValid(it)) it else 0.0
    }

    val k = 2.0 / (period + 1.0)
    val result = MutableList(safeValues.size) { 0.0 }
    var ema = safeValues.first()

    for (i in safeValues.indices) {
      ema = if (i == 0) {
        safeValues[i]
      } else {
        safeValues[i] * k + ema * (1.0 - k)
      }
      result[i] = ema
    }

    return result
  }

  fun computeBollingerSeries(
    closes: List<Double>,
    period: Int = 20,
    stdMultiplier: Double = 2.0,
  ): Triple<List<Double>, List<Double>, List<Double>> {
    if (closes.isEmpty()) {
      return Triple(emptyList(), emptyList(), emptyList())
    }

    val safeCloses = closes.map {
      if (isValid(it)) it else 0.0
    }

    val safePeriod = period.coerceAtLeast(1)
    val safeMultiplier =
      if (isValid(stdMultiplier)) stdMultiplier.coerceAtLeast(0.0) else 2.0

    val upper = MutableList(safeCloses.size) { 0.0 }
    val middle = MutableList(safeCloses.size) { 0.0 }
    val lower = MutableList(safeCloses.size) { 0.0 }

    for (i in safeCloses.indices) {
      val start = (i - safePeriod + 1).coerceAtLeast(0)
      val window = safeCloses.subList(start, i + 1)
      val mean = window.average()

      val variance = if (window.size <= 1) {
        0.0
      } else {
        window.sumOf { (it - mean) * (it - mean) } / window.size
      }

      val std = sqrt(variance.coerceAtLeast(0.0))

      middle[i] = mean
      upper[i] = mean + safeMultiplier * std
      lower[i] = mean - safeMultiplier * std
    }

    return Triple(upper, middle, lower)
  }

  fun computeAtr(
    candles: List<Candle>,
    period: Int = 14,
  ): Double {
    if (candles.isEmpty()) return 0.0

    val safePeriod = period.coerceAtLeast(1)
    val trueRanges = mutableListOf<Double>()

    for (i in candles.indices) {
      val current = candles[i]

      if (
        !isValid(current.high) ||
        !isValid(current.low) ||
        !isValid(current.close)
      ) {
        continue
      }

      val range = (current.high - current.low).coerceAtLeast(0.0)

      val tr = if (i == 0) {
        range
      } else {
        val previousClose = candles[i - 1].close

        if (!isValid(previousClose)) {
          range
        } else {
          maxOf(
            range,
            abs(current.high - previousClose),
            abs(current.low - previousClose),
          )
        }
      }

      if (isValid(tr)) {
        trueRanges.add(tr)
      }
    }

    if (trueRanges.isEmpty()) return 0.0

    return trueRanges
      .takeLast(safePeriod)
      .average()
      .let { if (isValid(it)) it.coerceAtLeast(0.0) else 0.0 }
  }

  fun analyze(candles: List<Candle>): IndicatorSnapshot {
    require(candles.isNotEmpty()) {
      "Candles list must not be empty"
    }

    val closes = candles.map {
      require(isValid(it.close)) {
        "Candle close contains invalid price"
      }
      it.close
    }

    val ema9Series = computeEmaSeries(closes, 9)
    val ema21Series = computeEmaSeries(closes, 21)

    val (bbUpper, bbMiddle, bbLower) =
      computeBollingerSeries(
        closes,
        period = 20,
        stdMultiplier = 2.0,
      )

    val lastIdx = candles.lastIndex
    val prevIdx = (lastIdx - 1).coerceAtLeast(0)

    val currentClose = closes[lastIdx]
    val upper = bbUpper[lastIdx]
    val mid = bbMiddle[lastIdx]
    val lower = bbLower[lastIdx]

    val bandSpan = (upper - lower).coerceAtLeast(1e-9)
    val bandwidthRatio =
      if (abs(mid) > 1e-12) bandSpan / abs(mid) else 0.0

    val percentB =
      ((currentClose - lower) / bandSpan).coerceIn(-0.5, 1.5)

    val volWindow = candles
      .dropLast(1)
      .takeLast(10)
      .ifEmpty { candles }

    val validVolumes = volWindow
      .map { it.volume }
      .filter { isValid(it) && it >= 0.0 }

    val avgVolume = validVolumes
      .average()
      .takeIf { isValid(it) && it > 0.0 }
      ?: 1e-6

    val currentVolume = candles.last().volume
      .takeIf { isValid(it) && it >= 0.0 }
      ?: 0.0

    val volumeRatio = currentVolume / avgVolume

    return IndicatorSnapshot(
      ema9Series = ema9Series,
      ema21Series = ema21Series,
      bbUpperSeries = bbUpper,
      bbMiddleSeries = bbMiddle,
      bbLowerSeries = bbLower,
      currentEma9 = ema9Series[lastIdx],
      previousEma9 = ema9Series[prevIdx],
      currentEma21 = ema21Series[lastIdx],
      previousEma21 = ema21Series[prevIdx],
      bollinger = BollingerBands(
        upper = upper,
        middle = mid,
        lower = lower,
        bandwidthRatio = bandwidthRatio,
        percentB = percentB,
      ),
      atr = computeAtr(candles, 14),
      averageVolume = avgVolume,
      currentVolume = currentVolume,
      volumeRatio = volumeRatio,
    )
  }
}
