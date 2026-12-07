package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import org.junit.Assert.assertTrue
import org.junit.Test

class SwingStructureAnalyzerTest {
    @Test fun confirmsLocalHighsAndLowsWithAdaptiveProminence() {
        val candles = listOf(
            Candle(1.1000, 1.1010, 1.0990, 1.1000),
            Candle(1.1000, 1.1020, 1.0992, 1.1010),
            Candle(1.1010, 1.1050, 1.1000, 1.1020),
            Candle(1.1020, 1.1020, 1.0990, 1.1000),
            Candle(1.1000, 1.1010, 1.0950, 1.0990),
            Candle(1.0990, 1.1020, 1.0988, 1.1010),
            Candle(1.1010, 1.1040, 1.1000, 1.1020),
            Candle(1.1020, 1.1020, 1.0989, 1.1000),
            Candle(1.1000, 1.1010, 1.0980, 1.0990)
        )
        val result = SwingStructureAnalyzer().analyze(candles)
        assertTrue(result.regularSwingHighs.isNotEmpty() || result.extremeSwingHigh != null)
        assertTrue(result.regularSwingLows.isNotEmpty() || result.extremeSwingLow != null)
        assertTrue(result.candleCount == candles.size)
    }

    @Test fun doesNotCreatePivotsFromTooLittleHistory() {
        val result = SwingStructureAnalyzer().analyze(
            listOf(Candle(1.0, 1.1, 0.9, 1.05), Candle(1.05, 1.08, 1.0, 1.04))
        )
        assertTrue(result.regularSwingHighs.isEmpty())
        assertTrue(result.regularSwingLows.isEmpty())
    }
}
