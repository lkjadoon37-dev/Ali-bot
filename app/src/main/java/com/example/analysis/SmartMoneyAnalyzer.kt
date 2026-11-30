
package com.example.analysis

import com.example.model.Candle
import com.example.model.TrendDirection
import kotlin.math.max

data class FairValueGap(
    val direction: TrendDirection,
    val lowerPrice: Double,
    val upperPrice: Double,
    val isActive: Boolean
)

data class OrderBlock(
    val direction: TrendDirection,
    val lowerPrice: Double,
    val upperPrice: Double,
    val isRetested: Boolean
)

data class SmartMoneySnapshot(
    val structure: String,
    val structureBreakPrice: Double?,
    val swingHighPrice: Double?,
    val swingLowPrice: Double?,
    val liquiditySweep: String,
    val fvg: FairValueGap?,
    val orderBlock: OrderBlock?,
    val bullishPoints: Int,
    val bearishPoints: Int,
    val summary: String
)

object SmartMoneyAnalyzer {

    fun analyze(candles: List<Candle>): SmartMoneySnapshot {
        if (candles.size < 12) {
            return SmartMoneySnapshot(
                structure = "INSUFFICIENT CANDLES",
                structureBreakPrice = null,
                swingHighPrice = null,
                swingLowPrice = null,
                liquiditySweep = "UNKNOWN",
                fvg = null,
                orderBlock = null,
                bullishPoints = 0,
                bearishPoints = 0,
                summary = "SMC WAIT: Need at least 12 candles"
            )
        }

        val last = candles.last()
        val recent = candles.takeLast(30)

        // Confirmed local swing points from actual candle highs and lows.
        val swingHighs = recent.dropLast(2).windowed(3)
            .filter {
                it[1].high >= it[0].high &&
                    it[1].high > it[2].high
            }
            .map { it[1].high }

        val swingLows = recent.dropLast(2).windowed(3)
            .filter {
                it[1].low <= it[0].low &&
                    it[1].low < it[2].low
            }
            .map { it[1].low }

        val priorHigh = swingHighs.lastOrNull()
        val priorLow = swingLows.lastOrNull()

        // A structure break is confirmed only by candle close beyond
        // the actual previously identified swing level.
        val bullishBreak = priorHigh != null && last.close > priorHigh
        val bearishBreak = priorLow != null && last.close < priorLow

        val priorTrend = if (candles.size >= 6) {
            val old = candles[candles.lastIndex - 5]
            when {
                last.close > old.close -> TrendDirection.BULLISH
                last.close < old.close -> TrendDirection.BEARISH
                else -> TrendDirection.SIDEWAYS
            }
        } else {
            TrendDirection.SIDEWAYS
        }

        val structure = when {
            bullishBreak && priorTrend == TrendDirection.BEARISH ->
                "BULLISH CHoCH"

            bearishBreak && priorTrend == TrendDirection.BULLISH ->
                "BEARISH CHoCH"

            bullishBreak -> "BULLISH BOS"
            bearishBreak -> "BEARISH BOS"
            else -> "NO STRUCTURE BREAK"
        }

        // Store the exact broken swing price, not the latest candle close.
        val structureBreakPrice = when {
            bullishBreak -> priorHigh
            bearishBreak -> priorLow
            else -> null
        }

        val sweepLow = priorLow != null &&
            last.low < priorLow &&
            last.close > priorLow

        val sweepHigh = priorHigh != null &&
            last.high > priorHigh &&
            last.close < priorHigh

        val liquiditySweep = when {
            sweepLow -> "SELL-SIDE LIQUIDITY SWEPT"
            sweepHigh -> "BUY-SIDE LIQUIDITY SWEPT"
            else -> "NO LIQUIDITY SWEEP"
        }

        val fvg = detectFvg(candles)
        val orderBlock = detectOrderBlock(
            candles,
            bullishBreak,
            bearishBreak
        )

        var bull = 0
        var bear = 0

        if (bullishBreak) bull += 2
        if (bearishBreak) bear += 2
        if (sweepLow) bull += 2
        if (sweepHigh) bear += 2

        if (fvg?.direction == TrendDirection.BULLISH) bull++
        if (fvg?.direction == TrendDirection.BEARISH) bear++

        if (orderBlock?.direction == TrendDirection.BULLISH) bull++
        if (orderBlock?.direction == TrendDirection.BEARISH) bear++

        val summary = when {
            bull > bear -> "SMART MONEY BULLISH ($bull:$bear)"
            bear > bull -> "SMART MONEY BEARISH ($bear:$bull)"
            else -> "SMART MONEY NEUTRAL"
        }

        return SmartMoneySnapshot(
            structure = structure,
            structureBreakPrice = structureBreakPrice,
            swingHighPrice = priorHigh,
            swingLowPrice = priorLow,
            liquiditySweep = liquiditySweep,
            fvg = fvg,
            orderBlock = orderBlock,
            bullishPoints = bull,
            bearishPoints = bear,
            summary = summary
        )
    }

    private fun detectFvg(candles: List<Candle>): FairValueGap? {
        if (candles.size < 3) return null

        for (i in candles.lastIndex - 1 downTo max(2, candles.size - 12)) {
            val first = candles[i - 2]
            val third = candles[i]

            if (third.low > first.high) {
                return FairValueGap(
                    direction = TrendDirection.BULLISH,
                    lowerPrice = first.high,
                    upperPrice = third.low,
                    isActive = candles.last().low > first.high
                )
            }

            if (third.high < first.low) {
                return FairValueGap(
                    direction = TrendDirection.BEARISH,
                    lowerPrice = third.high,
                    upperPrice = first.low,
                    isActive = candles.last().high < first.low
                )
            }
        }

        return null
    }

    private fun detectOrderBlock(
        candles: List<Candle>,
        bullishBreak: Boolean,
        bearishBreak: Boolean
    ): OrderBlock? {
        if (!bullishBreak && !bearishBreak) return null

        val last = candles.last()
        val searchStart = max(0, candles.lastIndex - 6)

        for (i in candles.lastIndex - 1 downTo searchStart) {
            val candle = candles[i]

            if (bullishBreak && !candle.isBullish) {
                return OrderBlock(
                    direction = TrendDirection.BULLISH,
                    lowerPrice = candle.low,
                    upperPrice = max(candle.open, candle.close),
                    isRetested = last.low <= max(candle.open, candle.close) &&
                        last.close >= candle.low
                )
            }

            if (bearishBreak && candle.isBullish) {
                return OrderBlock(
                    direction = TrendDirection.BEARISH,
                    lowerPrice = minOf(candle.open, candle.close),
                    upperPrice = candle.high,
                    isRetested = last.high >= minOf(candle.open, candle.close) &&
                        last.close <= candle.high
                )
            }
        }

        return null
    }
}
