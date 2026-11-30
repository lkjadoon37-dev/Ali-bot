
package com.example.analysis

import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SignalAnalysisResult
import com.example.model.SupportResistanceSummary

data class EmaPairSeries(
  val ema9: List<Double>,
  val ema21: List<Double>,
)

class SignalEngine {

  fun calculateEma(
    values: List<Double>,
    period: Int,
  ): List<Double> {
    return TechnicalIndicatorEngine.computeEmaSeries(values, period)
  }

  fun calculateEma9And21(closes: List<Double>): EmaPairSeries {
    return EmaPairSeries(
      ema9 = TechnicalIndicatorEngine.computeEmaSeries(closes, 9),
      ema21 = TechnicalIndicatorEngine.computeEmaSeries(closes, 21),
    )
  }

  fun calculateSupportResistance(
    candles: List<Candle>,
    currentPrice: Double,
  ): SupportResistanceSummary {
    val safePrice = currentPrice.takeIf { it.isFinite() } ?: 0.0
    val atr = TechnicalIndicatorEngine.computeAtr(candles, 14)

    return SupportResistanceDetector.detectZones(
      candles = candles,
      currentPrice = safePrice,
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
