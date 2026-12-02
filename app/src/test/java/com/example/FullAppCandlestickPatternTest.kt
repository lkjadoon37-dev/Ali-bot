package com.example

import com.example.analysis.CandlestickPatternEngine
import com.example.model.Candle
import com.example.model.CandlestickPattern
import org.junit.Assert.assertEquals
import org.junit.Test

class FullAppCandlestickPatternTest {

    private fun candle(open: Double, high: Double, low: Double, close: Double, index: Int) =
        Candle(index = index, open = open, high = high, low = low, close = close)

    @Test
    fun recognizesDragonflyDoji() {
        val result = CandlestickPatternEngine.detect(
            listOf(candle(100.00, 100.05, 99.00, 100.02, 0))
        )
        assertEquals(CandlestickPattern.DRAGONFLY_DOJI, result)
    }

    @Test
    fun recognizesHammerAfterDecline() {
        val result = CandlestickPatternEngine.detect(
            listOf(
                candle(102.0, 102.2, 101.0, 101.2, 0),
                candle(101.2, 101.4, 100.2, 100.4, 1),
                candle(100.4, 100.6, 99.6, 99.8, 2),
                candle(99.5, 99.8, 98.4, 99.7, 3)
            )
        )
        assertEquals(CandlestickPattern.HAMMER, result)
    }

    @Test
    fun recognizesShootingStarAfterRise() {
        val result = CandlestickPatternEngine.detect(
            listOf(
                candle(98.0, 98.4, 97.8, 98.3, 0),
                candle(98.3, 99.0, 98.2, 98.9, 1),
                candle(98.9, 99.6, 98.8, 99.5, 2),
                candle(99.4, 100.8, 99.3, 99.6, 3)
            )
        )
        assertEquals(CandlestickPattern.SHOOTING_STAR, result)
    }

    @Test
    fun recognizesBullishAndBearishEngulfing() {
        val bullish = CandlestickPatternEngine.detect(
            listOf(
                candle(101.0, 101.2, 99.8, 100.0, 0),
                candle(99.8, 101.3, 99.7, 101.1, 1)
            )
        )
        val bearish = CandlestickPatternEngine.detect(
            listOf(
                candle(100.0, 101.2, 99.8, 101.0, 0),
                candle(101.2, 101.3, 99.7, 99.8, 1)
            )
        )
        assertEquals(CandlestickPattern.BULLISH_ENGULFING, bullish)
        assertEquals(CandlestickPattern.BEARISH_ENGULFING, bearish)
    }

    @Test
    fun recognizesInsideAndOutsideBars() {
        val inside = CandlestickPatternEngine.detect(
            listOf(
                candle(100.0, 102.0, 98.0, 101.0, 0),
                candle(100.5, 101.5, 99.0, 100.8, 1)
            )
        )
        val outside = CandlestickPatternEngine.detect(
            listOf(
                candle(100.0, 101.0, 99.0, 100.5, 0),
                candle(99.5, 102.0, 98.0, 101.5, 1)
            )
        )
        assertEquals(CandlestickPattern.INSIDE_BAR, inside)
        assertEquals(CandlestickPattern.OUTSIDE_BAR, outside)
    }

    @Test
    fun recognizesMorningStarAfterDecline() {
        val result = CandlestickPatternEngine.detect(
            listOf(
                candle(104.0, 104.2, 102.8, 103.0, 0),
                candle(103.0, 103.2, 101.8, 102.0, 1),
                candle(102.0, 102.2, 100.8, 101.0, 2),
                candle(101.0, 101.1, 100.7, 100.9, 3),
                candle(100.8, 102.2, 100.7, 101.8, 4)
            )
        )
        assertEquals(CandlestickPattern.MORNING_STAR, result)
    }
}
