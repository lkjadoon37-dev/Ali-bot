package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandlestickPatternRecognitionTest {
    private val engine = PriceActionEngine()

    @Test fun dojiIsRecognizedAndWaits() {
        val signal = engine.analyze(Candle(10.0, 10.8, 9.2, 10.02), emptyList())
        assertEquals(Direction.WAIT, signal.direction)
        assertTrue(signal.reasons.any { it.startsWith("DOJI:") || it.startsWith("LONG-LEGGED DOJI:") })
    }

    @Test fun hammerAfterDeclineIsBullishEvidence() {
        val history = listOf(Candle(12.0, 12.2, 11.0, 11.2), Candle(11.2, 11.4, 10.5, 10.7), Candle(10.7, 10.9, 10.0, 10.2))
        val signal = engine.analyze(Candle(10.25, 10.35, 9.0, 10.15), history)
        assertTrue(signal.reasons.any { it.startsWith("HAMMER:") })
    }

    @Test fun shootingStarAfterRiseIsBearishEvidence() {
        val history = listOf(Candle(10.0, 10.5, 9.9, 10.4), Candle(10.4, 10.9, 10.3, 10.8), Candle(10.8, 11.2, 10.7, 11.1))
        val signal = engine.analyze(Candle(11.0, 12.2, 10.95, 11.1), history)
        assertTrue(signal.reasons.any { it.startsWith("SHOOTING STAR:") })
    }

    @Test fun bullishEngulfingSignalsOnItsCompletionCandle() {
        val previous = Candle(10.8, 10.9, 10.0, 10.1)
        val signal = engine.analyze(Candle(10.0, 11.0, 9.95, 10.95), listOf(previous))
        assertTrue(signal.reasons.any { it.startsWith("BULLISH ENGULFING:") })
        assertEquals(Direction.CALL, signal.direction)
        assertTrue(signal.reasons.any { it.contains("SIGNAL BASIS: BULLISH CANDLESTICK PATTERN") })
    }

    @Test fun bearishEngulfingSignalsOnItsCompletionCandle() {
        val previous = Candle(10.1, 10.9, 10.0, 10.8)
        val signal = engine.analyze(Candle(10.95, 11.0, 9.95, 10.0), listOf(previous))
        assertTrue(signal.reasons.any { it.startsWith("BEARISH ENGULFING:") })
        assertEquals(Direction.PUT, signal.direction)
        assertTrue(signal.reasons.any { it.contains("SIGNAL BASIS: BEARISH CANDLESTICK PATTERN") })
    }

    @Test fun insideBarDoesNotForceDirection() {
        val previous = Candle(10.0, 11.0, 9.0, 10.7)
        val signal = engine.analyze(Candle(10.4, 10.8, 9.4, 10.45), listOf(previous))
        assertTrue(signal.reasons.any { it.startsWith("INSIDE BAR:") })
    }

    @Test fun morningStarNeedsDowntrendContext() {
        val history = listOf(
            Candle(12.0, 12.1, 11.0, 11.1),
            Candle(11.1, 11.2, 10.2, 10.3)
        )
        val signal = engine.analyze(Candle(10.2, 11.0, 10.1, 10.9), history + Candle(10.3, 10.5, 10.15, 10.32))
        assertTrue(signal.reasons.any { it.startsWith("MORNING STAR:") })
    }
}
