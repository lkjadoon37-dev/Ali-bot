package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceActionEngineTest {
    private val engine = PriceActionEngine()

    @Test fun bullishOneSidedCandleCalls() {
        val s = engine.analyze(Candle(1.1000,1.1060,1.0998,1.1058), emptyList())
        assertEquals(Direction.CALL,s.direction)
        assertTrue(s.candleType.contains("BULLISH"))
        assertTrue("Confidence must not claim 80s probability", s.confidence <= 75)
    }

    @Test fun bearishOneSidedCandlePuts() {
        val s=engine.analyze(Candle(1.1060,1.1062,1.0998,1.1000),emptyList())
        assertEquals(Direction.PUT,s.direction)
        assertTrue(s.confidence <= 75)
    }

    @Test fun neutralDojiWaits() {
        val s=engine.analyze(Candle(1.1000,1.1010,1.0990,1.10005),emptyList())
        assertEquals(Direction.WAIT,s.direction)
    }

    @Test fun lowerWickRejectionWithoutTrendContextWaitsForConfirmation() {
        val s=engine.analyze(Candle(1.1010,1.1020,1.0950,1.1015),emptyList())
        assertEquals(Direction.WAIT,s.direction)
        assertTrue(s.reasons.any { it.contains("CONTEXT UNCLEAR") || it.contains("not a trade signal") })
    }

    @Test fun upperWickRejectionWithoutTrendContextWaitsForConfirmation() {
        val s=engine.analyze(Candle(1.0990,1.1050,1.0980,1.0985),emptyList())
        assertEquals(Direction.WAIT,s.direction)
        assertTrue(s.reasons.any { it.contains("CONTEXT UNCLEAR") || it.contains("not a trade signal") })
    }

    @Test fun bullishTrendBlocksUnconfirmedPut() {
        val rising = listOf(
            Candle(1.1000,1.1020,1.0995,1.1015),
            Candle(1.1015,1.1030,1.1010,1.1025),
            Candle(1.1025,1.1040,1.1020,1.1035),
            Candle(1.1035,1.1050,1.1030,1.1045),
            Candle(1.1045,1.1060,1.1040,1.1055)
        )
        val weakRed = Candle(1.1054,1.1075,1.1045,1.1045)
        val s = engine.analyze(weakRed, rising)
        assertEquals(Direction.WAIT, s.direction)
        assertTrue(s.reasons.any { it.contains("PUT blocked") })
    }

    @Test fun confirmedBearishEngulfingCanReverseBullishTrend() {
        val rising = listOf(
            Candle(1.1000,1.1020,1.0995,1.1015),
            Candle(1.1015,1.1030,1.1010,1.1025),
            Candle(1.1025,1.1040,1.1020,1.1035),
            Candle(1.1035,1.1050,1.1030,1.1045),
            Candle(1.1045,1.1060,1.1040,1.1055)
        )
        val engulf = Candle(1.1058,1.1060,1.1038,1.1040)
        val s = engine.analyze(engulf, rising)
        assertEquals(Direction.PUT, s.direction)
    }

    @Test fun contextAnalyzerDetectsConsecutiveReactionConfirmation() {
        val history=listOf(
            Candle(1.100,1.103,1.099,1.102),
            Candle(1.102,1.104,1.101,1.103),
            Candle(1.103,1.105,1.102,1.104),
            Candle(1.104,1.106,1.103,1.105),
            Candle(1.105,1.107,1.104,1.106)
        )
        val result=engine.analyze(Candle(1.106,1.109,1.105,1.108),history)
        assertTrue(result.reasons.any { it.contains("confirmed by consecutive closes") })
    }
}
