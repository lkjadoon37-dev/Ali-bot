
package com.example.analysis

import com.example.model.IndicatorSnapshot

data class TrendBiasResult(
    val bullish: Boolean = false,
    val bearish: Boolean = false,
    val bullishScore: Int = 0,
    val bearishScore: Int = 0,
    val summary: String = "EMA 21/50 bias unavailable",
)

object TrendBiasAnalyzer {

    private const val MIN_CANDLES_FOR_EMA50 = 50

    fun analyze(indicators: IndicatorSnapshot): TrendBiasResult {

        // EMA 50 confirmation is not reliable before 50 candles.
        if (indicators.ema50Series.size < MIN_CANDLES_FOR_EMA50) {
            return TrendBiasResult(
                summary = "EMA 21/50 bias waiting for 50 candles"
            )
        }

        val ema21 = indicators.currentEma21
        val previousEma21 = indicators.previousEma21
        val ema50 = indicators.currentEma50
        val previousEma50 = indicators.previousEma50

        val valuesValid = listOf(
            ema21,
            previousEma21,
            ema50,
            previousEma50
        ).all { it.isFinite() && it > 0.0 }

        if (!valuesValid) {
            return TrendBiasResult()
        }

        val bullish =
            ema21 > ema50 &&
                ema21 > previousEma21

        val bearish =
            ema21 < ema50 &&
                ema21 < previousEma21

        val bullishScore = if (bullish) 5 else 0
        val bearishScore = if (bearish) 5 else 0

        val summary = when {
            bullish ->
                "Bullish bias: EMA 21 above EMA 50 and rising"

            bearish ->
                "Bearish bias: EMA 21 below EMA 50 and falling"

            ema21 > ema50 ->
                "Mild bullish bias: EMA 21 above EMA 50"

            ema21 < ema50 ->
                "Mild bearish bias: EMA 21 below EMA 50"

            else ->
                "Neutral bias: EMA 21 and EMA 50 are close"
        }

        return TrendBiasResult(
            bullish = bullish,
            bearish = bearish,
            bullishScore = bullishScore,
            bearishScore = bearishScore,
            summary = summary,
        )
    }
}
