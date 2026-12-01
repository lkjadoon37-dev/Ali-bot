package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceActionEngineTest {
    private val engine = PriceActionEngine()

    @Test fun bullishOneSidedCandleCalls() {
        val c = Candle(1.1000, 1.1060, 1.0998, 1.1058)
        val s = engine.analyze(c, emptyList())
        assertEquals(Direction.CALL, s.direction)
        assertTrue(s.candleType.contains("BULLISH"))
    }

    @Test fun bearishOneSidedCandlePuts() {
        val c = Candle(1.1060, 1.1062, 1.0998, 1.1000)
        val s = engine.analyze(c, emptyList())
        assertEquals(Direction.PUT, s.direction)
    }

    @Test fun neutralDojiWaits() {
        val c = Candle(1.1000, 1.1010, 1.0990, 1.10005)
        val s = engine.analyze(c, emptyList())
        assertEquals(Direction.WAIT, s.direction)
    }

    @Test fun lowerWickRejectionCalls() {
        val c = Candle(1.1010, 1.1020, 1.0950, 1.1015)
        val s = engine.analyze(c, emptyList())
        assertEquals(Direction.CALL, s.direction)
    }

    @Test fun upperWickRejectionPuts() {
        val c = Candle(1.0990, 1.1050, 1.0980, 1.0995)
        val s = engine.analyze(c, emptyList())
        assertEquals(Direction.PUT, s.direction)
    }
}
