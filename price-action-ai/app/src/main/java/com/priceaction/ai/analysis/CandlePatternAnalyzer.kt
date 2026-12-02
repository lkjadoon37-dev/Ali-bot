package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs

/**
 * OHLC-based candle-shape recognition. Pattern names are descriptive, not standalone trade signals.
 * A reversal pattern is actionable only after the following CLOSED candle breaks its range.
 */
internal class CandlePatternAnalyzer {
    data class Result(
        val name: String = "MIXED",
        val bullishConfirmation: Boolean = false,
        val bearishConfirmation: Boolean = false,
        val blockDirection: Boolean = false,
        val reasons: List<String> = emptyList()
    )

    fun analyze(current: Candle, previous: List<Candle>): Result {
        val shape = classify(current, previous)
        val reasons = mutableListOf<String>()
        if (shape.name != "MIXED") reasons += "Candle pattern: ${shape.name}"

        // The immediately preceding CLOSED candle may now be confirmed by this candle.
        val prior = previous.lastOrNull()
        val priorHistory = if (previous.size > 1) previous.dropLast(1) else emptyList()
        val priorShape = prior?.let { classify(it, priorHistory) }
        val bullConfirmed = prior != null &&
            priorShape?.name in setOf("HAMMER", "INVERTED HAMMER") &&
            current.close > prior.high && current.bullish
        val bearConfirmed = prior != null &&
            priorShape?.name in setOf("SHOOTING STAR", "HANGING MAN") &&
            current.close < prior.low && current.bearish

        if (bullConfirmed) reasons += "Bullish confirmation: closed candle broke above the prior reversal candle high"
        if (bearConfirmed) reasons += "Bearish confirmation: closed candle broke below the prior reversal candle low"

        val currentIsIndecision = shape.name == "DOJI" || shape.name == "SPINNING TOP"
        val currentIsUnconfirmedReversal = shape.name in setOf(
            "HAMMER", "INVERTED HAMMER", "SHOOTING STAR", "HANGING MAN",
            "LOWER-WICK REJECTION (CONTEXT UNCLEAR)", "UPPER-WICK REJECTION (CONTEXT UNCLEAR)"
        )
        val blocked = (currentIsIndecision || currentIsUnconfirmedReversal) && !bullConfirmed && !bearConfirmed
        if (currentIsIndecision) reasons += "Indecision candle: wait for the next CLOSED candle to break its high or low"
        if (currentIsUnconfirmedReversal) reasons += "Reversal shape is not a trade signal until a later CLOSED candle confirms it"
        return Result(
            name = when {
                bullConfirmed -> "CONFIRMED BULLISH REVERSAL"
                bearConfirmed -> "CONFIRMED BEARISH REVERSAL"
                else -> shape.name
            },
            bullishConfirmation = bullConfirmed,
            bearishConfirmation = bearConfirmed,
            blockDirection = blocked,
            reasons = reasons
        )
    }

    private data class Shape(val name: String)

    private fun classify(c: Candle, history: List<Candle>): Shape {
        val range = c.high - c.low
        if (!range.isFinite() || range <= 1e-9) return Shape("MIXED")
        val body = abs(c.close - c.open)
        val bodyRatio = body / range
        val upper = c.high - maxOf(c.open, c.close)
        val lower = minOf(c.open, c.close) - c.low
        val upperRatio = upper / range
        val lowerRatio = lower / range
        val bodyLow = minOf(c.open, c.close)
        val bodyHigh = maxOf(c.open, c.close)
        val bodyCenter = ((bodyLow + bodyHigh) / 2.0 - c.low) / range
        val trend = trend(history)

        // Check asymmetric rejection wicks before DOJI: a tiny real body with
        // one dominant wick is a rejection candle, not a neutral doji.
        val longLower = lower >= maxOf(body * 2.0, range * 0.45)
        val longUpper = upper >= maxOf(body * 2.0, range * 0.45)
        val shortUpper = upperRatio <= 0.25
        val shortLower = lowerRatio <= 0.25

        if (bodyRatio <= 0.35 && longLower && shortUpper && bodyCenter >= 0.60) {
            return Shape(when (trend) {
                Trend.DOWN -> "HAMMER"
                Trend.UP -> "HANGING MAN"
                Trend.UNKNOWN -> "LOWER-WICK REJECTION (CONTEXT UNCLEAR)"
            })
        }
        if (bodyRatio <= 0.35 && longUpper && shortLower && bodyCenter <= 0.40) {
            return Shape(when (trend) {
                Trend.DOWN -> "INVERTED HAMMER"
                Trend.UP -> "SHOOTING STAR"
                Trend.UNKNOWN -> "UPPER-WICK REJECTION (CONTEXT UNCLEAR)"
            })
        }

        // Only classify as indecision after ruling out a clear one-sided wick rejection.
        if (bodyRatio <= 0.10) return Shape("DOJI")
        if (bodyRatio <= 0.30 && upperRatio >= 0.20 && lowerRatio >= 0.20) {
            return Shape("SPINNING TOP")
        }
        return Shape("MIXED")
    }

    private enum class Trend { UP, DOWN, UNKNOWN }

    private fun trend(candles: List<Candle>): Trend {
        val sample = candles.takeLast(5)
        if (sample.size < 4) return Trend.UNKNOWN
        val moves = sample.zipWithNext { a, b -> b.close - a.close }
        val up = moves.count { it > 1e-9 }
        val down = moves.count { it < -1e-9 }
        val net = sample.last().close - sample.first().open
        val avgRange = sample.map { it.range }.average().coerceAtLeast(1e-9)
        return when {
            down >= 3 && net < -avgRange * 0.25 -> Trend.DOWN
            up >= 3 && net > avgRange * 0.25 -> Trend.UP
            else -> Trend.UNKNOWN
        }
    }
}
