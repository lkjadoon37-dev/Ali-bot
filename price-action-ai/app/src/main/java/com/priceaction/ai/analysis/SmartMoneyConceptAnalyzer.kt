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

        // A gap alone is not enough for a valid FVG. The middle candle must
        // show directional displacement and close through the recent structure.
        for (middle in 5 until candles.lastIndex) {
            val first = candles[middle - 1]
            val impulse = candles[middle]
            val third = candles[middle + 1]
            val structure = candles.subList(middle - 5, middle)
            val displacement = impulse.range >= medianRange * 1.20 &&
                impulse.bodyRatio >= 0.55
            val bullishDisplacement = displacement && impulse.bullish &&
                impulse.closeLocation >= 0.68 &&
                impulse.close > structure.maxOf { it.high }
            val bearishDisplacement = displacement && impulse.bearish &&
                impulse.closeLocation <= 0.32 &&
                impulse.close < structure.minOf { it.low }

            if (bullishDisplacement && third.low - first.high >= minGap) {
                val bottom = first.high
                val top = third.low
                val later = candles.drop(middle + 2)
                // Full fill is reached only when price traverses the entire gap.
                val filled = later.any { it.low <= bottom }
                val mitigated = later.any { it.low < top && it.high > bottom }
                found += SmartMoneyZone(middle - 1, top, bottom, "FVG", "BULLISH",
                    when { filled -> "FILLED"; mitigated -> "MITIGATED"; else -> "OPEN" })
            }
            if (bearishDisplacement && first.low - third.high >= minGap) {
                val bottom = third.high
                val top = first.low
                val later = candles.drop(middle + 2)
                val filled = later.any { it.high >= top }
                val mitigated = later.any { it.high > bottom && it.low < top }
                found += SmartMoneyZone(middle - 1, top, bottom, "FVG", "BEARISH",
                    when { filled -> "FILLED"; mitigated -> "MITIGATED"; else -> "OPEN" })
            }
        }

        // Require an impulsive close beyond the prior five-candle range and the
        // last opposing candle before that displacement: avoids arbitrary OB tags.
        for (i in 5 until candles.size) {
            val impulse = candles[i]
            if (impulse.range < medianRange * 1.20 || impulse.bodyRatio < 0.55) continue
            val prior = candles.subList(i - 5, i)
            val bullishBreak = impulse.bullish && impulse.closeLocation >= 0.72 &&
                impulse.close > prior.maxOf { it.high }
            val bearishBreak = impulse.bearish && impulse.closeLocation <= 0.28 &&
                impulse.close < prior.minOf { it.low }
            if (!bullishBreak && !bearishBreak) continue
            val obIndex = (i - 1 downTo i - 5).firstOrNull { index ->
                if (bullishBreak) candles[index].bearish else candles[index].bullish
            } ?: continue
            val ob = candles[obIndex]
            val top = maxOf(ob.open, ob.close)
            val bottom = minOf(ob.open, ob.close)
            if (top <= bottom) continue
            val later = candles.drop(i + 1)
            // Wick tests/mitigation do not invalidate an OB. Only a candle
            // closing beyond the complete source-candle wick invalidates it.
            val invalidated = if (bullishBreak) later.any { it.close < ob.low }
                else later.any { it.close > ob.high }
            val mitigated = later.any { it.low <= top && it.high >= bottom }
            found += SmartMoneyZone(obIndex, top, bottom, "OB",
                if (bullishBreak) "BULLISH" else "BEARISH",
                when { invalidated -> "INVALID"; mitigated -> "MITIGATED"; else -> "FRESH" })
        }

        return found
            .filter { it.topPrice.isFinite() && it.bottomPrice.isFinite() && it.topPrice > it.bottomPrice }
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
