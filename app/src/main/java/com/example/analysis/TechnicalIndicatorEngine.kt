package com.example.analysis

import com.example.model.BollingerBands
import com.example.model.Candle
import com.example.model.IndicatorSnapshot
import kotlin.math.abs
import kotlin.math.sqrt

object TechnicalIndicatorEngine {

  fun computeEmaSeries(values: List<Double>, period: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    if (period <= 1) return values
    val k = 2.0 / (period + 1.0)
    val result = MutableList(values.size) { values.first() }
    var ema = values.first()
    for (i in values.indices) {
      ema = if (i == 0) values[0] else (values[i] * k) + (ema * (1.0 - k))
      result[i] = ema
    }
    return result
  }

  fun computeBollingerSeries(
    closes: List<Double>,
    period: Int = 20,
    stdMultiplier: Double = 2.0,
  ): Triple<List<Double>, List<Double>, List<Double>> {
    if (closes.isEmpty()) return Triple(emptyList(), emptyList(), emptyList())
    val upper = MutableList(closes.size) { closes.first() }
    val middle = MutableList(closes.size) { closes.first() }
    val lower = MutableList(closes.size) { closes.first() }

    for (i in closes.indices) {
      val start = (i - period + 1).coerceAtLeast(0)
      val window = closes.subList(start, i + 1)
      val mean = window.average()
      val variance =
        if (window.size <= 1) 0.0
        else window.sumOf { (it - mean) * (it - mean) } / window.size
      val std = sqrt(variance)
      middle[i] = mean
      upper[i] = mean + stdMultiplier * std
      lower[i] = mean - stdMultiplier * std
    }
    return Triple(upper, middle, lower)
  }

  fun computeAtr(candles: List<Candle>, period: Int = 14): Double {
    if (candles.isEmpty()) return 0.0
    if (candles.size == 1) return candles.first().totalRange
    val trueRanges = mutableListOf<Double>()
    for (i in candles.indices) {
      val cur = candles[i]
      val tr =
        if (i == 0) {
          cur.high - cur.low
        } else {
          val prevClose = candles[i - 1].close
          maxOf(
            cur.high - cur.low,
            abs(cur.high - prevClose),
            abs(cur.low - prevClose),
          )
        }
      trueRanges.add(tr)
    }
    val lookback = trueRanges.takeLast(period.coerceAtLeast(1))
    return lookback.average().coerceAtLeast(1e-8)
  }

  fun analyze(candles: List<Candle>): IndicatorSnapshot {
    require(candles.isNotEmpty()) { "Candles list must not be empty" }

    val closes = candles.map { it.close }
    val ema9Series = computeEmaSeries(closes, 9)
    val ema21Series = computeEmaSeries(closes, 21)
    val (bbUpper, bbMiddle, bbLower) = computeBollingerSeries(closes, period = 20, stdMultiplier = 2.0)

    val lastIdx = candles.lastIndex
    val prevIdx = (lastIdx - 1).coerceAtLeast(0)

    val currentClose = closes[lastIdx]
    val upper = bbUpper[lastIdx]
    val mid = bbMiddle[lastIdx]
    val lower = bbLower[lastIdx]
    val bandSpan = (upper - lower).coerceAtLeast(1e-9)
    val bandwidthRatio = if (mid != 0.0) bandSpan / abs(mid) else 0.0
    val percentB = ((currentClose - lower) / bandSpan).coerceIn(-0.5, 1.5)

    val volWindow = candles.dropLast(1).takeLast(10).ifEmpty { candles }
    val avgVolume = volWindow.map { it.volume }.average().coerceAtLeast(1e-6)
    val currentVolume = candles.last().volume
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
      bollinger =
        BollingerBands(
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
