package com.example

import com.example.data.CandleHistoryBuffer
import com.example.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleHistoryBufferTest {
    private fun candle(index: Int, base: Double = 1.1000): Candle {
        val open = base + index * 0.0001
        val close = open + 0.00005
        return Candle(index, open, close + 0.00003, open - 0.00002, close)
    }

    @Test
    fun firstVisibleCandlesAreRetained() {
        val merged = CandleHistoryBuffer.merge(emptyList(), (0 until 12).map(::candle))
        assertEquals(12, merged.size)
    }

    @Test
    fun onlyNewCandlesAfterOverlappingWindowAreAppended() {
        val oldWindow = (0 until 12).map(::candle)
        val newWindow = (1 until 13).map(::candle)
        val merged = CandleHistoryBuffer.merge(oldWindow, newWindow)
        assertEquals(13, merged.size)
        assertEquals(12, merged.last().index)
    }

    @Test
    fun sameScreenWindowDoesNotDuplicateCandles() {
        val window = (0 until 12).map(::candle)
        assertEquals(12, CandleHistoryBuffer.merge(window, window).size)
    }

    @Test
    fun unmatchedWindowIsNotFalselyAppended() {
        val saved = (0 until 12).map(::candle)
        val unrelated = (100 until 112).map(::candle)
        val merged = CandleHistoryBuffer.merge(saved, unrelated)
        assertEquals(saved.size, merged.size)
        assertTrue(merged.last().close == saved.last().close)
    }
}
