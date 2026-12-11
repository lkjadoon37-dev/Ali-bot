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


    @Test fun brokenSwingHighIsNotDrawnAgainAfterPriceRecovers() {
        val candles = listOf(
            Candle(1.000, 1.010, 0.990, 1.000), Candle(1.000, 1.020, 0.995, 1.010),
            Candle(1.010, 1.050, 1.000, 1.020), Candle(1.020, 1.030, 0.995, 1.010),
            Candle(1.010, 1.025, 0.990, 1.000), Candle(1.000, 1.060, 0.999, 1.055),
            Candle(1.055, 1.070, 1.050, 1.065), Candle(1.065, 1.068, 1.040, 1.045),
            Candle(1.045, 1.060, 1.035, 1.055)
        )
        val result = SwingStructureAnalyzer().analyze(candles)
        val marks = result.regularSwingHighs + listOfNotNull(result.extremeSwingHigh)
        assertTrue(marks.none { kotlin.math.abs(it.price - 1.050) < 1e-9 })
    }

    @Test fun wickThroughSwingHighDoesNotInvalidateWithoutTwoCloses() {
        val candles = listOf(
            Candle(1.000, 1.010, 0.990, 1.000), Candle(1.000, 1.020, 0.995, 1.010),
            Candle(1.010, 1.050, 1.000, 1.020), Candle(1.020, 1.030, 0.995, 1.010),
            Candle(1.010, 1.025, 0.990, 1.000), Candle(1.000, 1.060, 0.999, 1.030),
            Candle(1.030, 1.040, 1.010, 1.020), Candle(1.020, 1.035, 1.005, 1.025)
        )
        val result = SwingStructureAnalyzer().analyze(candles)
        val marks = result.regularSwingHighs + listOfNotNull(result.extremeSwingHigh)
        assertTrue(marks.any { kotlin.math.abs(it.price - 1.050) < 1e-9 })
    }

    @Test fun brokenSwingLowIsNotDrawnAgainAfterPriceRecovers() {
        val candles = listOf(
            Candle(1.040, 1.050, 1.030, 1.040), Candle(1.040, 1.045, 1.020, 1.030),
            Candle(1.030, 1.040, 0.950, 1.020), Candle(1.020, 1.035, 0.980, 1.010),
            Candle(1.010, 1.030, 0.990, 1.020), Candle(1.020, 1.025, 0.940, 0.945),
            Candle(0.945, 0.950, 0.930, 0.935), Candle(0.935, 0.980, 0.925, 0.975),
            Candle(0.975, 1.000, 0.960, 0.990)
        )
        val result = SwingStructureAnalyzer().analyze(candles)
        val marks = result.regularSwingLows + listOfNotNull(result.extremeSwingLow)
        assertTrue(marks.none { kotlin.math.abs(it.price - 0.950) < 1e-9 })
    }
}
