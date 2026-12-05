package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandlePatternAnalyzerTest {
    private val analyzer = CandlePatternAnalyzer()

    private fun downTrend() = listOf(
        Candle(10.0, 10.1, 9.8, 9.9),
        Candle(9.9, 10.0, 9.6, 9.7),
        Candle(9.7, 9.8, 9.4, 9.5),
        Candle(9.5, 9.6, 9.2, 9.3),
        Candle(9.3, 9.4, 9.0, 9.1)
    )

    private fun upTrend() = listOf(
        Candle(9.0, 9.2, 8.9, 9.1),
        Candle(9.1, 9.4, 9.0, 9.3),
        Candle(9.3, 9.6, 9.2, 9.5),
        Candle(9.5, 9.8, 9.4, 9.7),
        Candle(9.7, 10.0, 9.6, 9.9)
    )

    @Test fun recognizesDojiAndBlocksImmediateTrade() {
        val result = analyzer.analyze(Candle(9.5, 9.8, 9.2, 9.5), downTrend())
        assertEquals("DOJI", result.name)
        assertTrue(result.blockDirection)
    }

    @Test fun recognizesSpinningTop() {
        val result = analyzer.analyze(Candle(9.40, 9.8, 9.1, 9.54), downTrend())
        assertEquals("SPINNING TOP", result.name)
        assertTrue(result.blockDirection)
    }

    @Test fun distinguishesHammerFromInvertedHammer() {
        val history = downTrend()
        val hammer = analyzer.analyze(Candle(9.2, 9.45, 8.7, 9.4), history)
        val inverted = analyzer.analyze(Candle(9.1, 9.8, 9.05, 9.3), history)
        assertEquals("HAMMER", hammer.name)
        assertEquals("INVERTED HAMMER", inverted.name)
        assertTrue(hammer.blockDirection)
        assertTrue(inverted.blockDirection)
    }

    @Test fun identifiesShootingStarOnlyInUptrend() {
        val result = analyzer.analyze(Candle(9.7, 10.4, 9.65, 9.9), upTrend())
        assertEquals("SHOOTING STAR", result.name)
        assertTrue(result.blockDirection)
    }

    @Test fun waitsUntilFollowingClosedCandleBreaksHammerHigh() {
        val history = downTrend() + Candle(9.2, 9.45, 8.7, 9.4)
        val confirmation = Candle(9.4, 9.8, 9.35, 9.7)
        val result = analyzer.analyze(confirmation, history)
        assertEquals("CONFIRMED BULLISH REVERSAL", result.name)
        assertTrue(result.bullishConfirmation)
        assertTrue(!result.blockDirection)
    }
}
