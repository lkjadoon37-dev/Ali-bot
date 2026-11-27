package com.example.analysis

import com.example.model.AnalyzerMode
import com.example.model.BollingerBands
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SignalAnalysisResult
import com.example.model.SupportResistanceSummary
import kotlin.math.abs

data class EmaPairSeries(
  val ema9: List<Double>,
  val ema21: List<Double>,
)

data class BollingerSeries(
  val upper: List<Double>,
  val middle: List<Double>,
  val lower: List<Double>,
  val latest: BollingerBands,
)

/**
 * Unified technical analysis engine responsible for calculating EMA 9/21,
 * Bollinger Bands (20, 2.0), Support/Resistance zones, wick rejections,
 * and >=65% CALL/PUT vs WAIT signal confirmation.
 */
class SignalEngine {

  fun calculateEma(values: List<Double>, period: Int): List<Double> =
    TechnicalIndicatorEngine.computeEmaSeries(values, period)

  fun calculateEma9And21(closes: List<Double>): EmaPairSeries {
    return EmaPairSeries(
      ema9 = TechnicalIndicatorEngine.computeEmaSeries(closes, period = 9),
      ema21 = TechnicalIndicatorEngine.computeEmaSeries(closes, period = 21),
    )
  }

  fun calculateBollingerBands(
    closes: List<Double>,
    period: Int = 20,
    stdMultiplier: Double = 2.0,
  ): BollingerSeries {
    val (upper, middle, lower) =
      TechnicalIndicatorEngine.computeBollingerSeries(closes, period, stdMultiplier)
    if (closes.isEmpty()) {
      return BollingerSeries(
        upper = emptyList(),
        middle = emptyList(),
        lower = emptyList(),
        latest = BollingerBands(0.0, 0.0, 0.0, 0.0, 0.5),
      )
    }

    val lastUpper = upper.last()
    val lastMid = middle.last()
    val lastLower = lower.last()
    val lastClose = closes.last()
    val span = (lastUpper - lastLower).coerceAtLeast(1e-9)
    val bandwidthRatio = if (lastMid != 0.0) span / abs(lastMid) else 0.0
    val percentB = ((lastClose - lastLower) / span).coerceIn(-0.5, 1.5)

    return BollingerSeries(
      upper = upper,
      middle = middle,
      lower = lower,
      latest =
        BollingerBands(
          upper = lastUpper,
          middle = lastMid,
          lower = lastLower,
          bandwidthRatio = bandwidthRatio,
          percentB = percentB,
        ),
    )
  }

  fun calculateSupportResistance(
    candles: List<Candle>,
    currentPrice: Double,
  ): SupportResistanceSummary {
    val atr = TechnicalIndicatorEngine.computeAtr(candles, period = 14)
    return SupportResistanceDetector.detectZones(
      candles = candles,
      currentPrice = currentPrice,
      atr = atr,
    )
  }

  fun evaluateFrame(
    candles: List<Candle>,
    ocrReading: OcrFrameReading,
    mode: AnalyzerMode,
    priceIsNormalizedFallback: Boolean,
    timestampMs: Long = System.currentTimeMillis(),
  ): SignalAnalysisResult {
    return SignalConfirmationEngine.evaluate(
      candles = candles,
      ocrReading = ocrReading,
      mode = mode,
      priceIsNormalizedFallback = priceIsNormalizedFallback,
      timestampMs = timestampMs,
    )
  }
}
