
package com.example.analysis

import com.example.model.Candle
import com.example.model.TrendDirection
import kotlin.math.abs

data class FairValueGap(
    val direction: TrendDirection,
    val lowerPrice: Double,
    val upperPrice: Double,
    val isActive: Boolean,
    val status: String = "FRESH",
    val isFresh: Boolean = true,
    val mitigationPercent: Double = 0.0,
)

data class OrderBlock(
    val direction: TrendDirection,
    val lowerPrice: Double,
    val upperPrice: Double,
    val isRetested: Boolean,
    val status: String = "FRESH",
    val isFresh: Boolean = true,
    val isMitigated: Boolean = false,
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

    private data class BreakEvent(
        val index: Int,
        val direction: TrendDirection,
        val level: Double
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
        val lastIndex = recent.lastIndex
        val last = recent[lastIndex]

        val swingHighs = mutableListOf<SwingPoint>()
        val swingLows = mutableListOf<SwingPoint>()

        // Confirmed pivots: two candles on the left,
        // one completed candle on the right.
        for (i in 2 until recent.size - 1) {
            val candle = recent[i]

            val isSwingHigh =
                candle.high > recent[i - 1].high &&
                    candle.high >= recent[i - 2].high &&
                    candle.high > recent[i + 1].high

            val isSwingLow =
                candle.low < recent[i - 1].low &&
                    candle.low <= recent[i - 2].low &&
                    candle.low < recent[i + 1].low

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

            else ->
                TrendDirection.SIDEWAYS
        }

        // Search recent completed candles for a genuine
        // close crossing a previously confirmed swing.
        val breakEvent = findRecentBreak(
            candles = recent,
            swingHighs = swingHighs,
            swingLows = swingLows
        )

        val bullishBreak =
            breakEvent?.direction == TrendDirection.BULLISH

        val bearishBreak =
            breakEvent?.direction == TrendDirection.BEARISH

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

        val structureBreakPrice =
            breakEvent?.level

        // Liquidity sweep is evaluated on the latest candle.
        val sweepLow =
            priorLow != null &&
                last.low < priorLow.price &&
                last.close > priorLow.price

        val sweepHigh =
            priorHigh != null &&
                last.high > priorHigh.price &&
                last.close < priorHigh.price

        val liquiditySweep = when {
            sweepLow ->
                "SELL-SIDE LIQUIDITY SWEPT"

            sweepHigh ->
                "BUY-SIDE LIQUIDITY SWEPT"

            else ->
                "NO LIQUIDITY SWEEP"
        }

        val atr = calculateAtr(recent)

        val fvg = detectFvg(
            candles = recent,
            atr = atr
        )

        val orderBlock = if (breakEvent != null) {
            detectOrderBlock(
                candles = recent,
                breakEvent = breakEvent
            )
        } else {
            null
        }

        var bull = 0
        var bear = 0

        if (bullishBreak) bull += 2
        if (bearishBreak) bear += 2

        if (sweepLow) bull += 2
        if (sweepHigh) bear += 2

        if (fvg?.direction == TrendDirection.BULLISH) {
            bull++
        }

        if (fvg?.direction == TrendDirection.BEARISH) {
            bear++
        }

        if (
            orderBlock?.direction == TrendDirection.BULLISH &&
            !orderBlock.isMitigated
        ) {
            bull++
        }

        if (
            orderBlock?.direction == TrendDirection.BEARISH &&
            !orderBlock.isMitigated
        ) {
            bear++
        }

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

    private fun findRecentBreak(
        candles: List<Candle>,
        swingHighs: List<SwingPoint>,
        swingLows: List<SwingPoint>
    ): BreakEvent? {

        if (candles.size < 3) return null

        val firstIndex = (candles.lastIndex - 4)
            .coerceAtLeast(1)

        // Newest confirmed crossing takes priority.
        for (i in candles.lastIndex downTo firstIndex) {

            val previousClose = candles[i - 1].close
            val currentClose = candles[i].close

            val availableHigh = swingHighs.lastOrNull {
                it.index + 1 < i
            }

            val availableLow = swingLows.lastOrNull {
                it.index + 1 < i
            }

            val bullishCross =
                availableHigh != null &&
                    previousClose <= availableHigh.price &&
                    currentClose > availableHigh.price

            val bearishCross =
                availableLow != null &&
                    previousClose >= availableLow.price &&
                    currentClose < availableLow.price

            if (bullishCross && bearishCross) {
                continue
            }

            if (bullishCross && availableHigh != null) {
                return BreakEvent(
                    index = i,
                    direction = TrendDirection.BULLISH,
                    level = availableHigh.price
                )
            }

            if (bearishCross && availableLow != null) {
                return BreakEvent(
                    index = i,
                    direction = TrendDirection.BEARISH,
                    level = availableLow.price
                )
            }
        }

        return null
    }

    private fun calculateAtr(
        candles: List<Candle>
    ): Double {

        if (candles.size < 2) return 0.0

        val startIndex =
            (candles.size - 15).coerceAtLeast(1)

        val trueRanges =
            (startIndex until candles.size).mapNotNull { index ->

                val candle = candles[index]
                val previous = candles[index - 1]

                val range = maxOf(
                    candle.high - candle.low,
                    abs(candle.high - previous.close),
                    abs(candle.low - previous.close)
                )

                range.takeIf {
                    it.isFinite() && it > 0.0
                }
            }

        return trueRanges.average().takeIf {
            it.isFinite() && it > 0.0
        } ?: 0.0
    }

    private fun detectFvg(
        candles: List<Candle>,
        atr: Double
    ): FairValueGap? {

        if (candles.size < 3) return null

        val minimumGapSize =
            if (atr > 0.0) atr * 0.10 else 0.0

        for (i in candles.lastIndex downTo 2) {

            val first = candles[i - 2]
            val third = candles[i]

            if (
                !first.high.isFinite() ||
                !first.low.isFinite() ||
                !third.high.isFinite() ||
                !third.low.isFinite()
            ) continue

            // Bullish Fair Value Gap.
            if (third.low > first.high) {

                val lower = first.high
                val upper = third.low
                val gapSize = upper - lower

                if (gapSize < minimumGapSize) continue

                val laterCandles =
                    candles.subList(i + 1, candles.size)

                val lowestLaterPrice =
                    laterCandles.minOfOrNull { it.low }

                val mitigationPercent =
                    if (lowestLaterPrice == null) {
                        0.0
                    } else {
                        (
                            (upper - lowestLaterPrice) /
                                gapSize * 100.0
                        ).coerceIn(0.0, 100.0)
                    }

                if (mitigationPercent >= 100.0) continue

                val fresh = mitigationPercent <= 0.0

                return FairValueGap(
                    direction = TrendDirection.BULLISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isActive = true,
                    status = if (fresh) "FRESH" else "TESTED",
                    isFresh = fresh,
                    mitigationPercent = mitigationPercent
                )
            }

            // Bearish Fair Value Gap.
            if (third.high < first.low) {

                val lower = third.high
                val upper = first.low
                val gapSize = upper - lower

                if (gapSize < minimumGapSize) continue

                val laterCandles =
                    candles.subList(i + 1, candles.size)

                val highestLaterPrice =
                    laterCandles.maxOfOrNull { it.high }

                val mitigationPercent =
                    if (highestLaterPrice == null) {
                        0.0
                    } else {
                        (
                            (highestLaterPrice - lower) /
                                gapSize * 100.0
                        ).coerceIn(0.0, 100.0)
                    }

                if (mitigationPercent >= 100.0) continue

                val fresh = mitigationPercent <= 0.0

                return FairValueGap(
                    direction = TrendDirection.BEARISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isActive = true,
                    status = if (fresh) "FRESH" else "TESTED",
                    isFresh = fresh,
                    mitigationPercent = mitigationPercent
                )
            }
        }

        return null
    }

    private fun detectOrderBlock(
        candles: List<Candle>,
        breakEvent: BreakEvent
    ): OrderBlock? {

        val breakIndex = breakEvent.index
        if (breakIndex < 1) return null

        val searchStart =
            (breakIndex - 8).coerceAtLeast(0)

        for (i in breakIndex - 1 downTo searchStart) {

            val candle = candles[i]

            if (
                breakEvent.direction == TrendDirection.BULLISH &&
                !candle.isBullish
            ) {

                val lower = candle.low
                val upper = candle.open

                if (upper <= lower) continue

                val laterCandles =
                    candles.subList(i + 1, candles.size)

                val wasRetested =
                    laterCandles.any { later ->
                        later.low <= upper &&
                            later.high >= lower
                    }

                val isMitigated =
                    laterCandles.any { later ->
                        later.close < lower
                    }

                val status = when {
                    isMitigated -> "MITIGATED"
                    wasRetested -> "TESTED"
                    else -> "FRESH"
                }

                return OrderBlock(
                    direction = TrendDirection.BULLISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isRetested = wasRetested,
                    status = status,
                    isFresh = status == "FRESH",
                    isMitigated = isMitigated
                )
            }

            if (
                breakEvent.direction == TrendDirection.BEARISH &&
                candle.isBullish
            ) {

                val lower = candle.open
                val upper = candle.high

                if (upper <= lower) continue

                val laterCandles =
                    candles.subList(i + 1, candles.size)

                val wasRetested =
                    laterCandles.any { later ->
                        later.high >= lower &&
                            later.low <= upper
                    }

                val isMitigated =
                    laterCandles.any { later ->
                        later.close > upper
                    }

                val status = when {
                    isMitigated -> "MITIGATED"
                    wasRetested -> "TESTED"
                    else -> "FRESH"
                }

                return OrderBlock(
                    direction = TrendDirection.BEARISH,
                    lowerPrice = lower,
                    upperPrice = upper,
                    isRetested = wasRetested,
                    status = status,
                    isFresh = status == "FRESH",
                    isMitigated = isMitigated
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
