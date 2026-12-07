package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMoneyConceptAnalyzerTest {
    @Test fun detectsBullishThreeCandleFairValueGap() {
        val candles = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0012, 1.0002, 1.0010),
            Candle(1.0025, 1.0035, 1.0022, 1.0032),
            Candle(1.0032, 1.0040, 1.0030, 1.0038),
            Candle(1.0038, 1.0042, 1.0035, 1.0040),
            Candle(1.0040, 1.0044, 1.0038, 1.0042),
            Candle(1.0042, 1.0046, 1.0040, 1.0044),
            Candle(1.0044, 1.0048, 1.0042, 1.0046)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.any { it.kind == "FVG" && it.direction == "BULLISH" })
    }

    @Test fun detectsOrderBlockOnlyAfterDisplacementBreak() {
        val candles = listOf(
            Candle(1.1000, 1.1010, 1.0995, 1.1005),
            Candle(1.1005, 1.1012, 1.1000, 1.1008),
            Candle(1.1008, 1.1015, 1.1004, 1.1010),
            Candle(1.1010, 1.1014, 1.1005, 1.1008),
            Candle(1.1008, 1.1010, 1.0998, 1.1000),
            Candle(1.1000, 1.1008, 1.0999, 1.1005),
            Candle(1.1005, 1.1040, 1.1004, 1.1038),
            Candle(1.1038, 1.1042, 1.1034, 1.1040)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.any { it.kind == "OB" && it.direction == "BULLISH" })
    }

    @Test fun returnsNoZonesForInsufficientHistory() {
        assertTrue(SmartMoneyConceptAnalyzer().analyze(
            listOf(Candle(1.0, 1.1, 0.9, 1.05))
        ).isEmpty())
    }
}
