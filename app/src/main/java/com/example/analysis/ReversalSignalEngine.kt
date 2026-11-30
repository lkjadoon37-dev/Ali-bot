
package com.example.analysis

import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.SignalAction
import com.example.model.TrendDirection

data class ReversalSignalResult(
    val signal: SignalAction,
    val confidencePercent: Int,
    val phase: String,
    val earlyWarning: Boolean,
    val confirmed: Boolean,
    val summary: String,
)

object ReversalSignalEngine {

    fun analyze(candles: List<Candle>): ReversalSignalResult {
        val valid = candles.filter {
            it.open.isFinite() &&
                it.high.isFinite() &&
                it.low.isFinite() &&
                it.close.isFinite() &&
                it.low > 0.0 &&
                it.high >= it.low &&
                it.open in it.low..it.high &&
                it.close in it.low..it.high
        }

        if (valid.size < 12) {
            return waitResult("REVERSAL WAIT: Need at least 12 valid candles")
        }

        val recent = valid.takeLast(30)
        val current = recent.last()
        val previous = recent.getOrNull(recent.lastIndex - 1)
            ?: return waitResult("REVERSAL WAIT: Previous candle unavailable")

        val structure = SmartMoneyAnalyzer.analyze(recent)
        val pattern = PriceActionAnalyzer.detectPattern(recent)

        val bullishSweep =
            structure.liquiditySweep.contains("SELL-SIDE")

        val bearishSweep =
            structure.liquiditySweep.contains("BUY-SIDE")

        val bullishWick =
            current.lowerWickRatio >= 0.35 &&
                current.lowerWick >= current.bodySize * 1.05 &&
                current.close >= current.low + current.totalRange * 0.55

        val bearishWick =
            current.upperWickRatio >= 0.35 &&
                current.upperWick >= current.bodySize * 1.05 &&
                current.close <= current.low + current.totalRange * 0.45

        val bullishPattern =
            pattern == CandlestickPattern.HAMMER ||
                pattern == CandlestickPattern.BULLISH_ENGULFING

        val bearishPattern =
            pattern == CandlestickPattern.SHOOTING_STAR ||
                pattern == CandlestickPattern.BEARISH_ENGULFING

        // Cache nullable structures before accessing their price fields.
        val orderBlock = structure.orderBlock
        val fvg = structure.fvg

        val bullishObReaction =
            orderBlock != null &&
                orderBlock.direction == TrendDirection.BULLISH &&
                current.low <= orderBlock.upperPrice &&
                current.close >= orderBlock.lowerPrice &&
                !orderBlock.isMitigated

        val bearishObReaction =
            orderBlock != null &&
                orderBlock.direction == TrendDirection.BEARISH &&
                current.high >= orderBlock.lowerPrice &&
                current.close <= orderBlock.upperPrice &&
                !orderBlock.isMitigated

        val bullishFvgReaction =
            fvg != null &&
                fvg.direction == TrendDirection.BULLISH &&
                current.low <= fvg.upperPrice &&
                current.close >= fvg.lowerPrice &&
                fvg.isActive

        val bearishFvgReaction =
            fvg != null &&
                fvg.direction == TrendDirection.BEARISH &&
                current.high >= fvg.lowerPrice &&
                current.close <= fvg.upperPrice &&
                fvg.isActive

        val bullishBreak =
            structure.structure.contains("BULLISH CHoCH")

        val bearishBreak =
            structure.structure.contains("BEARISH CHoCH")

        val bullishRejection = bullishWick || bullishPattern
        val bearishRejection = bearishWick || bearishPattern

        val bullishEarlyPoints =
            (if (bullishSweep) 2 else 0) +
                (if (bullishRejection) 1 else 0) +
                (if (bullishObReaction) 1 else 0) +
                (if (bullishFvgReaction) 1 else 0)

        val bearishEarlyPoints =
            (if (bearishSweep) 2 else 0) +
                (if (bearishRejection) 1 else 0) +
                (if (bearishObReaction) 1 else 0) +
                (if (bearishFvgReaction) 1 else 0)

        val bullishEarly =
            bullishEarlyPoints >= 2 &&
                bullishEarlyPoints > bearishEarlyPoints

        val bearishEarly =
            bearishEarlyPoints >= 2 &&
                bearishEarlyPoints > bullishEarlyPoints

        val bullishConfirmed =
            bullishEarly &&
                bullishBreak &&
                current.close > previous.close

        val bearishConfirmed =
            bearishEarly &&
                bearishBreak &&
                current.close < previous.close

        if (bullishConfirmed) {
            return ReversalSignalResult(
                signal = SignalAction.CALL,
                confidencePercent = (65 + bullishEarlyPoints * 5)
                    .coerceAtMost(90),
                phase = "CONFIRMED BULLISH REVERSAL",
                earlyWarning = true,
                confirmed = true,
                summary = "CALL: Bullish reversal confirmed by CHoCH and rejection",
            )
        }

        if (bearishConfirmed) {
            return ReversalSignalResult(
                signal = SignalAction.PUT,
                confidencePercent = (65 + bearishEarlyPoints * 5)
                    .coerceAtMost(90),
                phase = "CONFIRMED BEARISH REVERSAL",
                earlyWarning = true,
                confirmed = true,
                summary = "PUT: Bearish reversal confirmed by CHoCH and rejection",
            )
        }

        if (bullishEarly) {
            return ReversalSignalResult(
                signal = SignalAction.WAIT,
                confidencePercent = (35 + bullishEarlyPoints * 7)
                    .coerceAtMost(60),
                phase = "EARLY BULLISH WARNING",
                earlyWarning = true,
                confirmed = false,
                summary = "Early bullish reversal warning; waiting for CHoCH confirmation",
            )
        }

        if (bearishEarly) {
            return ReversalSignalResult(
                signal = SignalAction.WAIT,
                confidencePercent = (35 + bearishEarlyPoints * 7)
                    .coerceAtMost(60),
                phase = "EARLY BEARISH WARNING",
                earlyWarning = true,
                confirmed = false,
                summary = "Early bearish reversal warning; waiting for CHoCH confirmation",
            )
        }

        return waitResult("No clear reversal setup")
    }

    private fun waitResult(message: String) = ReversalSignalResult(
        signal = SignalAction.WAIT,
        confidencePercent = 0,
        phase = "NO REVERSAL",
        earlyWarning = false,
        confirmed = false,
        summary = message,
    )
}
