package com.example.analysis

import com.example.model.Candle
import com.example.model.SignalAction

/**
 * Standalone SMC decision engine.
 * It reads candle structure only and does not import or score technical indicators.
 */
data class SmartMoneySignalResult(
    val signal: SignalAction,
    val strengthPercent: Int,
    val snapshot: SmartMoneySnapshot,
    val explanation: String,
)

object SmartMoneySignalEngine {
    private const val MIN_DIRECTIONAL_POINTS = 2

    fun evaluate(candles: List<Candle>, reliableInput: Boolean): SmartMoneySignalResult {
        val snapshot = SmartMoneyAnalyzer.analyze(candles)
        val bullish = snapshot.bullishPoints >= MIN_DIRECTIONAL_POINTS &&
            snapshot.bullishPoints > snapshot.bearishPoints
        val bearish = snapshot.bearishPoints >= MIN_DIRECTIONAL_POINTS &&
            snapshot.bearishPoints > snapshot.bullishPoints

        val signal = when {
            !reliableInput || candles.size < 12 -> SignalAction.WAIT
            bullish -> SignalAction.CALL
            bearish -> SignalAction.PUT
            else -> SignalAction.WAIT
        }

        val dominantPoints = maxOf(snapshot.bullishPoints, snapshot.bearishPoints)
        // A directional strength score, not a statistically calibrated probability.
        val strength = if (signal == SignalAction.WAIT) 0
            else (50 + dominantPoints * 8).coerceIn(0, 98)

        val explanation = when (signal) {
            SignalAction.CALL -> "SMC CALL: bullish structure/liquidity evidence leads"
            SignalAction.PUT -> "SMC PUT: bearish structure/liquidity evidence leads"
            SignalAction.WAIT -> if (!reliableInput || candles.size < 12)
                "SMC WAIT: reliable completed candles required"
            else "SMC WAIT: no clear independent structure bias"
        }

        return SmartMoneySignalResult(
            signal = signal,
            strengthPercent = strength,
            snapshot = snapshot,
            explanation = explanation,
        )
    }
}
