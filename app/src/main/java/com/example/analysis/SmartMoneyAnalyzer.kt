
package com.example.analysis

import com.example.model.Candle
import com.example.model.TrendDirection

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

    private data class SwingPoint(
        val index: Int,
        val price: Double
    )

    fun analyze(candles: List<Candle>): SmartMoneySnapshot {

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
            return emptySnapshot(
                "SMC WAIT: Need at least 12 valid candles"
            )
        }

        val recent = valid.takeLast(30)
        val last = recent.last()
        val lastIndex = recent.lastIndex

        // Confirmed swings require two candles on both sides.
        // The latest candle is excluded as a swing centre.
        val swingHighs = mutableListOf<SwingPoint>()
        val swingLows = mutableListOf<SwingPoint>()

        for (i in 2 until recent.size - 2) {
            val candle = recent[i]

            val isSwingHigh =
                candle.high > recent[i - 1].high &&
                    candle.high >= recent[i - 2].high &&
                    candle.high > recent[i + 1].high &&
                    candle.high >= recent[i + 2].high

            val isSwingLow =
                candle.low < recent[i - 1].low &&
                    candle.low <= recent[i - 2].low &&
                    candle.low < recent[i + 1].low &&
                    candle.low <= recent[i + 2].low

            if (isSwingHigh) {
                swingHighs.add(
                    SwingPoint(i, candle.high)
                )
            }

            if (isSwingLow) {
                swingLows.add(
                    SwingPoint(i, candle.low)
                )
            }
        }

        val priorHigh = swingHighs.lastOrNull()
        val priorLow = swingLows.lastOrNull()

        // Determine the preceding structure from actual swing sequence.
        val lastTwoHighs = swingHighs.takeLast(2)
        val lastTwoLows = swingLows.takeLast(2)

        val higherHighs =
            lastTwoHighs.size == 2 &&
                lastTwoHighs[1].price > lastTwoHighs[0].price

        val lowerHighs =
            lastTwoHighs.size == 2 &&
                lastTwoHighs[1].price < lastTwoHighs[0].price

        val higherLows =
            lastTwoLows.size == 2 &&
                lastTwoLows[1].price > lastTwoLows[0].price

        val lowerLows =
            lastTwoLows.size == 2 &&
                lastTwoLows[1].price < lastTwoLows[0].price

        val priorTrend = when {
            higherHighs && higherLows ->
                TrendDirection.BULLISH

            lowerHighs && lowerLows ->
                TrendDirection.BEARISH

            else -> TrendDirection.SIDEWAYS
        }

        // Break must be a candle close beyond the actual swing price.
        val bullishBreak =
            priorHigh != null &&
                last.close > priorHigh.price

        val bearishBreak =
            priorLow != null &&
                last.close < priorLow.price

        val structure = when {
            bullishBreak &&
                priorTrend == TrendDirection.BEARISH ->
                "BULLISH CHoCH"

            bearishBreak &&
                priorTrend == TrendDirection.BULLISH ->
                "BEARISH CHoCH"

            bullishBreak ->
                "BULLISH BOS"

            bearishBreak ->
                "BEARISH BOS"

            else ->
                "NO STRUCTURE BREAK"
        }

        // Exact broken swing level, never the current candle close.
        val structureBreakPrice = when {
            bullishBreak -> priorHigh?.price
            bearishBreak -> priorLow?.price
            else -> null
        }

        val sweepLow =
            priorLow != null &&
                last.low < priorLow.price &&
                last.close > priorLow.price

        val sweepHigh =
            priorHigh != null &&
                last.high > priorHigh.price &&
                last.close < priorHigh.price

        val liquiditySweep = when {
            sweepLow -> "SELL-SIDE LIQUIDITY SWEPT"
            sweepHigh -> "BUY-SIDE LIQUIDITY SWEPT"
            else -> "NO LIQUIDITY SWEEP"
        }

        val fvg = detectFvg(recent)

        val orderBlock = detectOrderBlock(
            recent,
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
            bull > bear ->
                "SMART MONEY BULLISH ($bull:$bear)"

            bear > bull ->
                "SMART MONEY BEARISH ($bear:$bull)"

            else ->
                "SMART MONEY NEUTRAL"
        }

        return SmartMoneySnapshot(
            structure = structure,
            structureBreakPrice = structureBreakPrice,
            swingHighPrice = priorHigh?.price,
            swingLowPrice = priorLow?.price,
            liquiditySweep = liquiditySweep,
            fvg = fvg,
            orderBlock = orderBlock,
            bullishPoints = bull,
            bearishPoints = bear,
            summary = summary
        )
    }

    private fun detectFvg(
        candles: List<Candle>
    ): FairValueGap? {

        if (candles.size < 3) return null

        // Search newest three-candle gaps first.
        for (i in candles.lastIndex downTo 2) {

            val first = candles[i - 2]
            val middle = candles[i - 1]
            val third = candles[i]

            // Ignore invalid or zero-width gaps.
            if (
                !first.high.isFinite() ||
                !first.low.isFinite() ||
                !middle.high.isFinite() ||
                !middle.low.isFinite() ||
                !third.high.isFinite() ||
                !third.low.isFinite()
            ) continue

            // Bullish FVG: third candle low above first candle high.
            if (third.low > first.high) {

                val lower = first.high
                val upper = third.low

                // Fully mitigated when a later candle reaches
                // or passes the lower boundary.
                val fullyFilled = (i + 1..candles.lastIndex)
                    .any { index ->
                        candles[index].low <= lower
                    }

                if (!fullyFilled) {
                    return FairValueGap(
                        direction = TrendDirection.BULLISH,
                        lowerPrice = lower,
                        upperPrice = upper,
                        isActive = true
                    )
                }
            }

            // Bearish FVG: third candle high below first candle low.
            if (third.high < first.low) {

                val lower = third.high
                val upper = first.low

                // Fully mitigated when a later candle reaches
                // or passes the upper boundary.
                val fullyFilled = (i + 1..candles.lastIndex)
                    .any { index ->
                        candles[index].high >= upper
                    }

                if (!fullyFilled) {
                    return FairValueGap(
                        direction = TrendDirection.BEARISH,
                        lowerPrice = lower,
                        upperPrice = upper,
                        isActive = true
                    )
                }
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

        val lastIndex = candles.lastIndex
        if (lastIndex < 1) return null

        val searchStart = (lastIndex - 8).coerceAtLeast(0)

        // Find the nearest opposite-colour candle before the break.
        for (i in lastIndex - 1 downTo searchStart) {

            val candle = candles[i]

            if (bullishBreak && !candle.isBullish) {

                val lower = candle.low
                val upper = candle.open

                if (upper <= lower) continue

                val wasRetested = (i + 1 until lastIndex)
                    .any { index ->
                        val later = candles[index]
                        later.low <= upper &&
                            later.high >= lower
                    }

                return OrderBlock(
                    direction = TrendDirection.BULLISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isRetested = wasRetested
                )
            }

            if (bearishBreak && candle.isBullish) {

                val lower = candle.open
                val upper = candle.high

                if (upper <= lower) continue

                val wasRetested = (i + 1 until lastIndex)
                    .any { index ->
                        val later = candles[index]
                        later.high >= lower &&
                            later.low <= upper
                    }

                return OrderBlock(
                    direction = TrendDirection.BEARISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isRetested = wasRetested
                )
            }
        }

        return null
    }

    private fun emptySnapshot(
        message: String
    ) = SmartMoneySnapshot(
        structure = "INSUFFICIENT DATA",
        structureBreakPrice = null,
        swingHighPrice = null,
        swingLowPrice = null,
        liquiditySweep = "UNKNOWN",
        fvg = null,
        orderBlock = null,
        bullishPoints = 0,
        bearishPoints = 0,
        summary = message
    )
}
