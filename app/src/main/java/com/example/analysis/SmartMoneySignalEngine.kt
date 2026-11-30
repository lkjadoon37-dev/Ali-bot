package com.example.analysis

import com.example.model.Candle
import com.example.model.SignalAction
import com.example.model.TrendDirection
import kotlin.math.abs

data class SmartMoneySignalResult(
    val signal: SignalAction,
    val confidencePercent: Int,
    val decisionSummary: String,
    val structure: String,
    val structureBreakPrice: Double?,
    val swingHighPrice: Double?,
    val swingLowPrice: Double?,
    val liquiditySweep: String,
    val fvgDirection: String,
    val fvgLowerPrice: Double?,
    val fvgUpperPrice: Double?,
    val fvgActive: Boolean,
    val fvgStatus: String,
    val fvgMitigationPercent: Double,
    val orderBlockDirection: String,
    val orderBlockLowerPrice: Double?,
    val orderBlockUpperPrice: Double?,
    val orderBlockRetested: Boolean,
    val orderBlockStatus: String,
    val orderBlockFresh: Boolean,
    val orderBlockMitigated: Boolean,
    val bullishPoints: Int,
    val bearishPoints: Int,
    val summary: String,
)

object SmartMoneySignalEngine {

    private const val MIN_CANDLES = 12
    private const val MIN_POINTS = 3
    private const val MIN_SCORE_GAP = 2

    fun analyze(candles: List<Candle>): SmartMoneySignalResult {
        val snapshot = SmartMoneyAnalyzer.analyze(candles)

        if (candles.size < MIN_CANDLES) {
            return fromSnapshot(
                snapshot = snapshot,
                signal = SignalAction.WAIT,
                confidence = 0,
                decision = "SMC WAIT: Need at least 12 candles",
            )
        }

        val validCandles = candles.filter {
            it.open.isFinite() &&
                it.high.isFinite() &&
                it.low.isFinite() &&
                it.close.isFinite() &&
                it.low > 0.0 &&
                it.high >= it.low &&
                it.open in it.low..it.high &&
                it.close in it.low..it.high
        }

        if (validCandles.size < MIN_CANDLES) {
            return fromSnapshot(
                snapshot = snapshot,
                signal = SignalAction.WAIT,
                confidence = 0,
                decision = "SMC WAIT: Insufficient valid candle data",
            )
        }

        val current = validCandles.last()
        val swingHigh = snapshot.swingHighPrice
        val swingLow = snapshot.swingLowPrice

        var bullish = 0
        var bearish = 0

        // 1. Market structure: BOS / CHoCH.
        when {
            snapshot.structure.contains("BULLISH") -> bullish += 2
            snapshot.structure.contains("BEARISH") -> bearish += 2
        }

        // 2. Liquidity sweep.
        when {
            snapshot.liquiditySweep.contains("SELL-SIDE") ->
                bullish += 2

            snapshot.liquiditySweep.contains("BUY-SIDE") ->
                bearish += 2
        }

        // 3. Fair Value Gap.
        when (snapshot.fvg?.direction) {
            TrendDirection.BULLISH -> {
                if (snapshot.fvg.isActive) bullish++
            }

            TrendDirection.BEARISH -> {
                if (snapshot.fvg.isActive) bearish++
            }

            else -> Unit
        }

        // 4. Order Block.
        when (snapshot.orderBlock?.direction) {
            TrendDirection.BULLISH -> {
                if (!snapshot.orderBlock.isMitigated) bullish++
            }

            TrendDirection.BEARISH -> {
                if (!snapshot.orderBlock.isMitigated) bearish++
            }

            else -> Unit
        }

        // 5. Premium / Discount using the latest confirmed range.
        if (
            swingHigh != null &&
            swingLow != null &&
            swingHigh > swingLow
        ) {
            val equilibrium = (swingHigh + swingLow) / 2.0

            if (current.close < equilibrium) {
                bullish++
            } else if (current.close > equilibrium) {
                bearish++
            }
        }

        val difference = abs(bullish - bearish)

        val signal = when {
            bullish >= MIN_POINTS &&
                bullish - bearish >= MIN_SCORE_GAP ->
                SignalAction.CALL

            bearish >= MIN_POINTS &&
                bearish - bullish >= MIN_SCORE_GAP ->
                SignalAction.PUT

            else -> SignalAction.WAIT
        }

        val total = (bullish + bearish).coerceAtLeast(1)
        val winningPoints = maxOf(bullish, bearish)

        val confidence = when (signal) {
            SignalAction.CALL,
            SignalAction.PUT ->
                ((winningPoints.toDouble() / 7.0) * 100.0)
                    .toInt()
                    .coerceIn(0, 95)

            SignalAction.WAIT ->
                ((difference.toDouble() / total) * 50.0)
                    .toInt()
                    .coerceIn(0, 49)
        }

        val decision = when (signal) {
            SignalAction.CALL ->
                "SMC CALL: Bullish structure confirmation ($bullish:$bearish)"

            SignalAction.PUT ->
                "SMC PUT: Bearish structure confirmation ($bearish:$bullish)"

            SignalAction.WAIT ->
                "SMC WAIT: Structure confirmation insufficient ($bullish:$bearish)"
        }

        return fromSnapshot(
            snapshot = snapshot,
            signal = signal,
            confidence = confidence,
            decision = decision,
            bullishPoints = bullish,
            bearishPoints = bearish,
        )
    }

    private fun fromSnapshot(
        snapshot: SmartMoneySnapshot,
        signal: SignalAction,
        confidence: Int,
        decision: String,
        bullishPoints: Int = snapshot.bullishPoints,
        bearishPoints: Int = snapshot.bearishPoints,
    ): SmartMoneySignalResult {
        val fvg = snapshot.fvg
        val ob = snapshot.orderBlock

        return SmartMoneySignalResult(
            signal = signal,
            confidencePercent = confidence,
            decisionSummary = decision,
            structure = snapshot.structure,
            structureBreakPrice = snapshot.structureBreakPrice,
            swingHighPrice = snapshot.swingHighPrice,
            swingLowPrice = snapshot.swingLowPrice,
            liquiditySweep = snapshot.liquiditySweep,
            fvgDirection = fvg?.direction?.name ?: "None",
            fvgLowerPrice = fvg?.lowerPrice,
            fvgUpperPrice = fvg?.upperPrice,
            fvgActive = fvg?.isActive ?: false,
       u     fvgStatus = fvg?.status ?: "None",
            fvgMitigationPercent = fvg?.mitigationPercent ?: 0.0,
            orderBlockDirection = ob?.direction?.name ?: "None",
            orderBlockLowerPrice = ob?.lowerPrice,
            orderBlockUpperPrice = ob?.upperPrice,
            orderBlockRetested = ob?.isRetested ?: false,
            orderBlockStatus = ob?.status ?: "None",
            orderBlockFresh = ob?.isFresh ?: false,
            orderBlockMitigated = ob?.isMitigated ?: false,
            bullishPoints = bullishPoints,
            bearishPoints = bearishPoints,
            summary = "SMC ${signal.name}: $bullishPoints bullish / $bearishPoints bearish points",
        )
    }
}
