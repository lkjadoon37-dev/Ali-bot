package com.example.data

import com.example.model.Candle
import kotlin.math.abs

object CandleHistoryBuffer {
    private const val MIN_OVERLAP = 3
    private const val MAX_CANDLES = 300
    private const val RELATIVE_TOLERANCE = 0.00002

    fun merge(existing: List<Candle>, incoming: List<Candle>): List<Candle> {
        val cleanIncoming = incoming.filter(::isValid).takeLast(MAX_CANDLES)
        val cleanExisting = existing.filter(::isValid).takeLast(MAX_CANDLES)
        if (cleanIncoming.isEmpty()) return reindex(cleanExisting)
        if (cleanExisting.isEmpty()) return reindex(cleanIncoming)

        val maxOverlap = minOf(cleanExisting.size, cleanIncoming.size)
        val overlap = (maxOverlap downTo MIN_OVERLAP).firstOrNull { count ->
            val oldTail = cleanExisting.takeLast(count)
            val newHead = cleanIncoming.take(count)
            oldTail.indices.all { index -> sameCandle(oldTail[index], newHead[index]) }
        } ?: return reindex(cleanExisting)

        return reindex((cleanExisting + cleanIncoming.drop(overlap)).takeLast(MAX_CANDLES))
    }

    private fun sameCandle(a: Candle, b: Candle): Boolean =
        closeEnough(a.open, b.open) &&
            closeEnough(a.high, b.high) &&
            closeEnough(a.low, b.low) &&
            closeEnough(a.close, b.close)

    private fun closeEnough(a: Double, b: Double): Boolean {
        val tolerance = maxOf(abs(a), abs(b), 1.0) * RELATIVE_TOLERANCE
        return abs(a - b) <= tolerance
    }

    private fun isValid(candle: Candle): Boolean {
        val values = listOf(candle.open, candle.high, candle.low, candle.close)
        return values.all { it.isFinite() && it > 0.0 } &&
            candle.high >= maxOf(candle.open, candle.close) &&
            candle.low <= minOf(candle.open, candle.close) &&
            candle.high > candle.low
    }

    private fun reindex(candles: List<Candle>): List<Candle> =
        candles.mapIndexed { index, candle -> candle.copy(index = index) }
}
