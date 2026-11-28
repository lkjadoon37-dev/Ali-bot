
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

  fun calculateBollingerBands(
    closes: List<Double>,
    period: Int = 20,
    stdMultiplier: Double = 2.0,
  ): BollingerSeries {
    if (closes.isEmpty()) {
      return BollingerSeries(
        upper = emptyList(),
        middle = emptyList(),
        lower = emptyList(),
        latest = BollingerBands(
          upper = 0.0,
          middle = 0.0,
          lower = 0.0,
          bandwidthRatio = 0.0,
          percentB = 0.5,
        ),
      )
    }

    val (upper, middle, lower) =
      TechnicalIndicatorEngine.computeBollingerSeries(
        closes = closes,
        period = period,
        stdMultiplier = stdMultiplier,
      )

    val lastUpper = upper.last()
    val lastMiddle = middle.last()
    val lastLower = lower.last()
    val lastClose = closes.last()

    val span = (lastUpper - lastLower).coerceAtLeast(1e-9)

    val bandwidthRatio =
      if (abs(lastMiddle) > 1e-12) {
        span / abs(lastMiddle)
      } else {
        0.0
      }

    val percentB =
      ((lastClose - lastLower) / span).coerceIn(-0.5, 1.5)

    return BollingerSeries(
      upper = upper,
      middle = middle,
      lower = lower,
      latest = BollingerBands(
        upper = lastUpper,
        middle = lastMiddle,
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
