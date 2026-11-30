package com.example.analysis

import com.example.model.IndicatorSnapshot

data class TrendBiasResult(
    val bullish: Boolean = false,
    val bearish: Boolean = false,
    val bullishScore: Int = 0,
    val bearishScore: Int = 0,
    val summary: String = "EMA 9/21 bias unavailable",
)

object TrendBiasAnalyzer {

    fun analyze(indicators: IndicatorSnapshot): TrendBiasResult {
        val values = listOf(
            indicators.currentEma9,
            indicators.previousEma9,
            indicators.currentEma21,
            indicators.previousEma21,
        )
        if (values.any { !it.isFinite() || it <= 0.0 }) {
            return TrendBiasResult()
        }

        val bullish = indicators.currentEma9 > indicators.currentEma21 &&
            indicators.currentEma9 > indicators.previousEma9
        val bearish = indicators.currentEma9 < indicators.currentEma21 &&
            indicators.currentEma9 < indicators.previousEma9

        val summary = when {
            bullish -> "Bullish bias: EMA 9 above EMA 21 and rising"
            bearish -> "Bearish bias: EMA 9 below EMA 21 and falling"
            indicators.currentEma9 > indicators.currentEma21 -> "Mild bullish EMA 9/21 bias"
            indicators.currentEma9 < indicators.currentEma21 -> "Mild bearish EMA 9/21 bias"
            else -> "Neutral EMA 9/21 bias"
        }

        return TrendBiasResult(
            bullish = bullish,
            bearish = bearish,
            bullishScore = if (bullish) 5 else 0,
            bearishScore = if (bearish) 5 else 0,
            summary = summary,
        )
    }
}
