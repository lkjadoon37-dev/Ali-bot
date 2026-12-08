package com.priceaction.ai.analysis

import com.priceaction.ai.Candle

/** Detects displacement- and structure-confirmed fair-value gaps and order blocks. */
class SmartMoneyConceptAnalyzer(
    private val lookback: Int = 120,
    private val maxZonesPerType: Int = 4
) {
    fun analyze(input: List<Candle>): List<SmartMoneyZone> {
        val candles = input.takeLast(lookback)
        if (candles.size < 8) return emptyList()
        val ranges = candles.map { it.range }.filter { it.isFinite() && it > 0.0 }.sorted()
        val medianRange = ranges.getOrNull(ranges.size / 2) ?: return emptyList()
        if (medianRange <= 0.0) return emptyList()
        val minGap = medianRange * 0.08
        val found = mutableListOf<SmartMoneyZone>()

        // A structure pivot is confirmed only after two closed candles on its
        // right. The impulse candle itself can never confirm its own breakout.
        fun confirmedPivotBefore(endExclusive: Int, high: Boolean): Pair<Int, Double>? {
            return (2 until endExclusive - 2).mapNotNull { pivotIndex ->
                val pivot = candles[pivotIndex]
                val left = (pivotIndex - 2 until pivotIndex).map {
                    if (high) candles[it].high else candles[it].low
                }
                val right = (pivotIndex + 1..pivotIndex + 2).map {
                    if (high) candles[it].high else candles[it].low
                }
                val prominence = if (high) {
                    pivot.high - maxOf(left.maxOrNull() ?: pivot.high, right.maxOrNull() ?: pivot.high)
                } else {
                    minOf(left.minOrNull() ?: pivot.low, right.minOrNull() ?: pivot.low) - pivot.low
                }
                val pivotPrice = if (high) pivot.high else pivot.low
                val isPivot = if (high) {
                    left.all { it <= pivotPrice } && right.all { it < pivotPrice }
                } else {
                    left.all { it >= pivotPrice } && right.all { it > pivotPrice }
                }
                if (isPivot && prominence >= medianRange * 0.18) pivotIndex to pivotPrice else null
            }.lastOrNull()
        }

        // FVG: require a real three-candle imbalance AND a strong middle
        // displacement candle that closes beyond a previously confirmed swing.
        // This prevents ordinary large candles / tiny wick gaps becoming FVGs.
        for (middle in 5 until candles.lastIndex) {
            val first = candles[middle - 1]
            val impulse = candles[middle]
            val third = candles[middle + 1]
            val strongDisplacement = impulse.range >= medianRange * 1.35 &&
                impulse.bodyRatio >= 0.62 &&
                impulse.body >= medianRange * 0.75
            val brokenHigh = confirmedPivotBefore(middle, high = true)
            val brokenLow = confirmedPivotBefore(middle, high = false)
            val bullishDisplacement = strongDisplacement && impulse.bullish &&
                impulse.closeLocation >= 0.75 && brokenHigh != null &&
                impulse.close > brokenHigh.second
            val bearishDisplacement = strongDisplacement && impulse.bearish &&
                impulse.closeLocation <= 0.25 && brokenLow != null &&
                impulse.close < brokenLow.second
            val requiredGap = maxOf(medianRange * 0.12, impulse.body * 0.08)

            if (bullishDisplacement && third.low - first.high >= requiredGap) {
                val bottom = first.high
                val top = third.low
                val later = candles.drop(middle + 2)
                val filled = later.any { it.low <= bottom }
                val mitigated = later.any { it.low < top && it.high > bottom }
                found += SmartMoneyZone(middle - 1, top, bottom, "FVG", "BULLISH",
                    when { filled -> "FILLED"; mitigated -> "MITIGATED"; else -> "OPEN" })
            }
            if (bearishDisplacement && first.low - third.high >= requiredGap) {
                val bottom = third.high
                val top = first.low
                val later = candles.drop(middle + 2)
                val filled = later.any { it.high >= top }
                val mitigated = later.any { it.high > bottom && it.low < top }
                found += SmartMoneyZone(middle - 1, top, bottom, "FVG", "BEARISH",
                    when { filled -> "FILLED"; mitigated -> "MITIGATED"; else -> "OPEN" })
            }
        }

        // OB: the last opposite candle is selected only after a strong
        // displacement candle closes beyond a confirmed swing (BOS).
        for (i in 5 until candles.size) {
            val impulse = candles[i]
            val strongDisplacement = impulse.range >= medianRange * 1.35 &&
                impulse.bodyRatio >= 0.62 && impulse.body >= medianRange * 0.75
            if (!strongDisplacement) continue

            val brokenHigh = confirmedPivotBefore(i, high = true)
            val brokenLow = confirmedPivotBefore(i, high = false)
            val bullishBreak = impulse.bullish && impulse.closeLocation >= 0.75 &&
                brokenHigh != null && impulse.close > brokenHigh.second
            val bearishBreak = impulse.bearish && impulse.closeLocation <= 0.25 &&
                brokenLow != null && impulse.close < brokenLow.second
            if (!bullishBreak && !bearishBreak) continue

            val obIndex = (i - 1 downTo maxOf(0, i - 4)).firstOrNull { index ->
                if (bullishBreak) candles[index].bearish else candles[index].bullish
            } ?: continue
            val ob = candles[obIndex]
            // Use the complete source candle range (proximal and distal wick),
            // not just its body, as the order-block price zone.
            val top = ob.high
            val bottom = ob.low
            if (top <= bottom) continue
            val later = candles.drop(i + 1)
            val invalidated = if (bullishBreak) later.any { it.close < ob.low }
                else later.any { it.close > ob.high }
            val mitigated = later.any { it.low <= top && it.high >= bottom }
            found += SmartMoneyZone(obIndex, top, bottom, "OB",
                if (bullishBreak) "BULLISH" else "BEARISH",
                when { invalidated -> "INVALID"; mitigated -> "MITIGATED"; else -> "FRESH" })
        }

        return found
            .filter { it.topPrice.isFinite() && it.bottomPrice.isFinite() && it.topPrice > it.bottomPrice && it.status != "FILLED" && it.status != "INVALID" }
            .distinctBy { "${it.kind}:${it.direction}:${it.startIndex}:${it.topPrice}" }
            .sortedByDescending { it.startIndex }
            .groupBy { it.kind }
            .values
            .flatMap { it.take(maxZonesPerType) }
            .sortedBy { it.startIndex }
    }
}

data class SmartMoneyZone(
    val startIndex: Int,
    val topPrice: Double,
    val bottomPrice: Double,
    val kind: String,
    val direction: String,
    val status: String
)
