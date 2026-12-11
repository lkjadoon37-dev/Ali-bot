package com.priceaction.ai.analysis

import com.priceaction.ai.Candle

/** Finds confirmed two-sided pivots in closed-candle history. */
class SwingStructureAnalyzer(private val lookback: Int = 120, private val pivotRadius: Int = 2) {
    fun analyze(input: List<Candle>): SwingStructureSnapshot {
        val candles = input.takeLast(lookback)
        if (candles.size < pivotRadius * 2 + 3) return SwingStructureSnapshot(candleCount = candles.size)
        val highs = mutableListOf<Pair<Int, Double>>()
        val lows = mutableListOf<Pair<Int, Double>>()
        val ranges = candles.map { it.range }.filter { it.isFinite() && it > 0.0 }.sorted()
        val medianRange = ranges.getOrNull(ranges.size / 2) ?: 1e-9
        val minimumProminence = (medianRange * 0.18).coerceAtLeast(1e-9)

        for (i in pivotRadius until candles.size - pivotRadius) {
            val c = candles[i]
            val leftHighs = (i - pivotRadius until i).map { candles[it].high }
            val rightHighs = (i + 1..i + pivotRadius).map { candles[it].high }
            val leftLows = (i - pivotRadius until i).map { candles[it].low }
            val rightLows = (i + 1..i + pivotRadius).map { candles[it].low }
            val highProminence = c.high - maxOf(leftHighs.maxOrNull() ?: c.high, rightHighs.maxOrNull() ?: c.high)
            val lowProminence = minOf(leftLows.minOrNull() ?: c.low, rightLows.minOrNull() ?: c.low) - c.low
            // Deterministic plateau handling: a flat top/bottom is represented once.
            val pivotHigh = leftHighs.all { it <= c.high } && rightHighs.all { it < c.high }
            val pivotLow = leftLows.all { it >= c.low } && rightLows.all { it > c.low }
            if (pivotHigh && highProminence >= minimumProminence) highs += i to c.high
            if (pivotLow && lowProminence >= minimumProminence) lows += i to c.low
        }

        fun highContext(index: Int): String {
            val p = highs.indexOfFirst { it.first == index }
            if (p <= 0) return "FIRST CONFIRMED HIGH"
            return when {
                highs[p].second > highs[p - 1].second -> "HH"
                highs[p].second < highs[p - 1].second -> "LH"
                else -> "EQH"
            }
        }
        fun lowContext(index: Int): String {
            val p = lows.indexOfFirst { it.first == index }
            if (p <= 0) return "FIRST CONFIRMED LOW"
            return when {
                lows[p].second > lows[p - 1].second -> "HL"
                lows[p].second < lows[p - 1].second -> "LL"
                else -> "EQL"
            }
        }

        // A pivot line remains active only until two consecutive CLOSED
        // candles close beyond its price. Wick-only probes do not invalidate it.
        // Evaluate the complete post-pivot history so a later recovery cannot
        // bring a previously broken swing line back onto the chart.
        fun isBroken(pivot: Pair<Int, Double>, isHigh: Boolean): Boolean {
            for (index in pivot.first + 1 until candles.lastIndex) {
                val first = candles[index].close
                val second = candles[index + 1].close
                if (isHigh && first > pivot.second && second > pivot.second) return true
                if (!isHigh && first < pivot.second && second < pivot.second) return true
            }
            return false
        }
        val activeHighs = highs.filterNot { isBroken(it, isHigh = true) }
        val activeLows = lows.filterNot { isBroken(it, isHigh = false) }
        val highest = activeHighs.maxByOrNull { it.second }
        val lowest = activeLows.minByOrNull { it.second }
        val regularHighs = activeHighs.filterNot { it.first == highest?.first }.map {
            SwingMark(it.first, it.second, "SH", highContext(it.first), "BEARISH", "Confirmed active swing high")
        }
        val regularLows = activeLows.filterNot { it.first == lowest?.first }.map {
            SwingMark(it.first, it.second, "SL", lowContext(it.first), "BULLISH", "Confirmed active swing low")
        }
        val extremeHigh = highest?.let {
            SwingMark(it.first, it.second, "ESH", highContext(it.first), "BEARISH", "Highest unbroken confirmed swing high")
        }
        val extremeLow = lowest?.let {
            SwingMark(it.first, it.second, "ESL", lowContext(it.first), "BULLISH", "Lowest unbroken confirmed swing low")
        }
        val summary = when {
            highs.size >= 2 && lows.size >= 2 -> {
                val ht = when {
                    highs.last().second > highs[highs.lastIndex - 1].second -> "HH"
                    highs.last().second < highs[highs.lastIndex - 1].second -> "LH"
                    else -> "EQH"
                }
                val lt = when {
                    lows.last().second > lows[lows.lastIndex - 1].second -> "HL"
                    lows.last().second < lows[lows.lastIndex - 1].second -> "LL"
                    else -> "EQL"
                }
                "Recent structure: $ht / $lt"
            }
            else -> "Confirmed pivots: ${highs.size} swing highs, ${lows.size} swing lows"
        }
        return SwingStructureSnapshot(regularHighs, regularLows, extremeHigh, extremeLow, candles.size, summary)
    }
}

data class SwingMark(
    val candleIndex: Int, val price: Double, val kind: String,
    val structure: String, val bias: String, val context: String,
    val isExtreme: Boolean = kind == "ESH" || kind == "ESL"
)

data class SwingStructureSnapshot(
    val regularSwingHighs: List<SwingMark> = emptyList(),
    val regularSwingLows: List<SwingMark> = emptyList(),
    val extremeSwingHigh: SwingMark? = null,
    val extremeSwingLow: SwingMark? = null,
    val candleCount: Int = 0,
    val summary: String = "Not enough closed candles for swing structure"
)
