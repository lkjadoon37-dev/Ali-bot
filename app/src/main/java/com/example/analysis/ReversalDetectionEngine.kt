package com.example.analysis

import com.example.model.Candle
import com.example.model.IndicatorSnapshot
import com.example.model.SignalAction

/**
 * Standalone reversal detector. It does not consume SMC output and does not
 * affect the independent indicator or SMC decisions.
 *
 * Confidence is a rule-strength score, not a statistically calibrated win rate.
 */
data class ReversalDetectionResult(
    val signal: SignalAction,
    val phase: String,
    val confidencePercent: Int,
    val summary: String,
    val evidence: List<String>,
)

object ReversalDetectionEngine {
    fun evaluate(
        candles: List<Candle>,
        indicators: IndicatorSnapshot,
        reliableInput: Boolean,
    ): ReversalDetectionResult {
        if (!reliableInput || candles.size < 20) {
            return ReversalDetectionResult(
                SignalAction.WAIT,
                "INSUFFICIENT DATA",
                0,
                "Reversal WAIT: need 20 reliable completed candles",
                emptyList(),
            )
        }

        val last = candles.last()
        val previous = candles[candles.lastIndex - 1]
        val recent = candles.takeLast(20)
        val prior = recent.dropLast(3)
        val priorLow = prior.takeLast(8).minOf { it.low }
        val priorHigh = prior.takeLast(8).maxOf { it.high }

        val sweepLow = last.low < priorLow && last.close > priorLow
        val sweepHigh = last.high > priorHigh && last.close < priorHigh
        val bullishWick = last.lowerWickRatio >= 0.45 && last.close > last.open
        val bearishWick = last.upperWickRatio >= 0.45 && last.close < last.open
        val bullishEngulfing = last.isBullish && !previous.isBullish &&
            last.open <= previous.close && last.close >= previous.open
        val bearishEngulfing = !last.isBullish && previous.isBullish &&
            last.open >= previous.close && last.close <= previous.open

        val older = candles.takeLast(20).dropLast(5)
        val recentFive = candles.takeLast(5)
        val olderLow = older.takeLast(5).minOf { it.low }
        val recentLow = recentFive.minOf { it.low }
        val olderHigh = older.takeLast(5).maxOf { it.high }
        val recentHigh = recentFive.maxOf { it.high }

        val olderRsi = TechnicalIndicatorEngine.analyze(older).rsi14
        val recentRsi = TechnicalIndicatorEngine.analyze(candles.takeLast(15)).rsi14
        val bullishDivergence = recentLow < olderLow && recentRsi > olderRsi + 2.0
        val bearishDivergence = recentHigh > olderHigh && recentRsi < olderRsi - 2.0

        val bullishEarly = sweepLow || bullishWick || bullishDivergence
        val bearishEarly = sweepHigh || bearishWick || bearishDivergence
        val bullishConfirmed = bullishEarly &&
            (bullishEngulfing || last.close > previous.high)
        val bearishConfirmed = bearishEarly &&
            (bearishEngulfing || last.close < previous.low)

        val bullishScore = listOf(
            sweepLow, bullishWick, bullishDivergence, bullishEngulfing,
            last.close > previous.high
        ).count { it }
        val bearishScore = listOf(
            sweepHigh, bearishWick, bearishDivergence, bearishEngulfing,
            last.close < previous.low
        ).count { it }

        val signal = when {
            bullishConfirmed && bullishScore > bearishScore -> SignalAction.CALL
            bearishConfirmed && bearishScore > bullishScore -> SignalAction.PUT
            bullishEarly && !bearishEarly && bullishScore >= 2 -> SignalAction.CALL
            bearishEarly && !bullishEarly && bearishScore >= 2 -> SignalAction.PUT
            else -> SignalAction.WAIT
        }
        val confirmed = when (signal) {
            SignalAction.CALL -> bullishConfirmed
            SignalAction.PUT -> bearishConfirmed
            SignalAction.WAIT -> false
        }
        val score = when (signal) {
            SignalAction.CALL -> bullishScore
            SignalAction.PUT -> bearishScore
            SignalAction.WAIT -> 0
        }
        val confidence = if (signal == SignalAction.WAIT) 0
            else (45 + score * 10 + if (confirmed) 10 else 0).coerceIn(0, 95)
        val evidence = buildList {
            if (sweepLow) add("Sell-side liquidity sweep")
            if (sweepHigh) add("Buy-side liquidity sweep")
            if (bullishWick) add("Bullish lower-wick rejection")
            if (bearishWick) add("Bearish upper-wick rejection")
            if (bullishDivergence) add("Bullish RSI divergence")
            if (bearishDivergence) add("Bearish RSI divergence")
            if (bullishEngulfing) add("Bullish engulfing candle")
            if (bearishEngulfing) add("Bearish engulfing candle")
            if (last.close > previous.high) add("Close broke previous candle high")
            if (last.close < previous.low) add("Close broke previous candle low")
        }
        val phase = when {
            signal == SignalAction.WAIT -> "NO SETUP"
            confirmed -> "CONFIRMED REVERSAL"
            else -> "EARLY WARNING"
        }
        val summary = when (signal) {
            SignalAction.CALL -> "Bullish reversal $phase • rule strength $confidence%"
            SignalAction.PUT -> "Bearish reversal $phase • rule strength $confidence%"
            SignalAction.WAIT -> "No clear reversal: wait for stronger evidence"
        }

        return ReversalDetectionResult(signal, phase, confidence, summary, evidence)
    }
}
