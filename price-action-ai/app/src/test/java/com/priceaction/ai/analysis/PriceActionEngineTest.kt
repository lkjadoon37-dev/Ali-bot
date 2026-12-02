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

    @Test fun sustainedBullishSequenceCallsInsteadOfStaleBearishBias() {
        val history = listOf(
            Candle(1.1000, 1.1012, 1.0998, 1.1010),
            Candle(1.1010, 1.1020, 1.1008, 1.1018),
            Candle(1.1018, 1.1028, 1.1016, 1.1026),
            Candle(1.1026, 1.1034, 1.1024, 1.1032)
        )
        val latestClosed = Candle(1.1032, 1.1040, 1.1030, 1.1038)
        val s = engine.analyze(latestClosed, history)
        assertEquals(Direction.CALL, s.direction)
        assertTrue(s.reasons.any { it.contains("Confirmed bullish momentum") })
    }

    @Test fun sustainedBearishSequencePuts() {
        val history = listOf(
            Candle(1.1040, 1.1042, 1.1028, 1.1030),
            Candle(1.1030, 1.1032, 1.1020, 1.1022),
            Candle(1.1022, 1.1024, 1.1012, 1.1014),
            Candle(1.1014, 1.1016, 1.1006, 1.1008)
        )
        val latestClosed = Candle(1.1008, 1.1010, 1.1000, 1.1002)
        val s = engine.analyze(latestClosed, history)
        assertEquals(Direction.PUT, s.direction)
        assertTrue(s.reasons.any { it.contains("Confirmed bearish momentum") })
    }


    @Test fun repeatedStrongSupportRejectionCallsAfterBullishClose() {
        val history = listOf(
            Candle(1.1020, 1.1030, 1.1000, 1.1025),
            Candle(1.1025, 1.1032, 1.1001, 1.1010),
            Candle(1.1010, 1.1020, 1.1000, 1.1015),
            Candle(1.1015, 1.1018, 1.1001, 1.1002)
        )
        val bullishBounce = Candle(1.1004, 1.1020, 1.1000, 1.1018)
        val s = engine.analyze(bullishBounce, history)
        assertEquals(Direction.WAIT, s.direction)
        assertTrue(s.supportLevel == null)
        assertTrue(s.reasons.any { it.contains("NEXT fully closed candle") })
    }

    @Test fun repeatedSupportRetestBlocksPutEvenIfCurrentCandleIsRed() {
        val history = listOf(
            Candle(1.1020, 1.1030, 1.1000, 1.1025),
            Candle(1.1025, 1.1032, 1.1001, 1.1010),
            Candle(1.1010, 1.1020, 1.1000, 1.1015),
            Candle(1.1015, 1.1020, 1.1001, 1.1010)
        )
        val redRetest = Candle(1.1010, 1.1012, 1.1000, 1.1002)
        val s = engine.analyze(redRetest, history)
        assertEquals(Direction.WAIT, s.direction)
        assertTrue(s.supportLevel == null)
    }

    @Test fun latestOpposingCandleBlocksPrematureReversalSignal() {
        val history = listOf(
            Candle(1.1000, 1.1012, 1.0998, 1.1010),
            Candle(1.1010, 1.1020, 1.1008, 1.1018),
            Candle(1.1018, 1.1028, 1.1016, 1.1026),
            Candle(1.1026, 1.1034, 1.1024, 1.1032)
        )
        val latestClosed = Candle(1.1032, 1.1033, 1.1022, 1.1024)
        val s = engine.analyze(latestClosed, history)
        assertEquals(Direction.WAIT, s.direction)
    }

    @Test fun repeatedSwingLowsProduceStrongSupport() {
        val candles=mutableListOf<Candle>()
        repeat(28){i->candles+=if(i==4||i==10||i==16||i==22) Candle(1.1009,1.1013,1.1000,1.1011) else Candle(1.1015,1.1022,1.1010,1.1018)}
        candles+=Candle(1.1005,1.1020,1.1000,1.1017)
        val levels=PriceLevelAnalyzer().analyze(candles)
        assertTrue(levels.supportPrice!=null);assertTrue(levels.supportTouches>=3);assertTrue(levels.supportStrength>=55);assertTrue(levels.supportRejection)
        assertTrue(levels.supportNear)
    }
    @Test fun unconfirmedBearishEngulfingWaitsForNextClosedCandle() {
        val history=listOf(Candle(1.1020,1.1030,1.1010,1.1012),Candle(1.1012,1.1020,1.1008,1.1018),Candle(1.1018,1.1024,1.1014,1.1022))
        val engulfing=Candle(1.1022,1.1023,1.1000,1.1002)
        val signal=engine.analyze(engulfing,history)
        assertEquals(Direction.WAIT,signal.direction)
        assertTrue(signal.reasons.any{it.contains("NEXT fully closed candle")})
    }

    @Test fun repeatedSwingHighsProduceStrongResistance() {
        val candles=mutableListOf<Candle>()
        repeat(28){i->candles+=if(i==4||i==10||i==16||i==22) Candle(1.1011,1.1020,1.1008,1.1009) else Candle(1.1010,1.1012,1.1000,1.1005)}
        candles+=Candle(1.1015,1.1020,1.1000,1.1003)
        val levels=PriceLevelAnalyzer().analyze(candles)
        assertTrue(levels.resistancePrice!=null)
        assertTrue(levels.resistanceTouches>=3)
        assertTrue(levels.resistanceStrength>=55)
        assertTrue(levels.resistanceRejection)
        assertTrue(levels.resistanceNear)
    }

    @Test fun hammerNeedsFollowingClosedCandleConfirmation() {
        val history=listOf(
            Candle(1.1030,1.1032,1.1020,1.1022),
            Candle(1.1022,1.1024,1.1010,1.1012),
            Candle(1.1012,1.1014,1.1000,1.1002),
            Candle(1.1005,1.1008,1.0990,1.1006)
        )
        val confirmation=Candle(1.1006,1.1012,1.1005,1.1011)
        val signal=engine.analyze(confirmation,history)
        assertTrue(signal.reasons.any{it.contains("Bullish reversal pattern confirmed")})
    }
}
