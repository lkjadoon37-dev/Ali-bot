package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketConfluenceAnalyzerTest {
    @Test fun alignedBullishStructureSupportFvgAndOrderBlockIncreaseBullScore() {
        val candles = listOf(Candle(1.1000, 1.1020, 1.0990, 1.1018))
        val levels = PriceLevelSnapshot(
            supportNear = true,
            supportRejection = true
        )
        val swings = SwingStructureSnapshot(
            regularSwingHighs = listOf(
                SwingMark(2, 1.1050, "SH", "HH", "BEARISH", "Confirmed high")
            ),
            regularSwingLows = listOf(
                SwingMark(3, 1.0990, "SL", "HL", "BULLISH", "Confirmed higher low")
            )
        )
        val zones = listOf(
            SmartMoneyZone(1, 1.1020, 1.1000, "FVG", "BULLISH", "OPEN"),
            SmartMoneyZone(2, 1.1015, 1.0995, "OB", "BULLISH", "FRESH")
        )

        val result = MarketConfluenceAnalyzer().analyze(candles, levels, swings, zones)

        assertTrue(result.bullishScore >= 30)
        assertEquals(0, result.bearishScore)
        assertTrue(result.bullishEvidence.any { it.contains("HH + HL") })
        assertTrue(result.bullishEvidence.any { it.contains("FVG") })
        assertTrue(result.bullishEvidence.any { it.contains("order-block") })
    }

    @Test fun bearishConfluenceUsesLowerHighLowerLowAndBearishZones() {
        val candles = listOf(Candle(1.1000, 1.1010, 1.0980, 1.0982))
        val levels = PriceLevelSnapshot(resistanceNear = true, resistanceRejection = true)
        val swings = SwingStructureSnapshot(
            regularSwingHighs = listOf(SwingMark(2, 1.1050, "SH", "LH", "BEARISH", "Lower high")),
            regularSwingLows = listOf(SwingMark(3, 1.0980, "SL", "LL", "BULLISH", "Lower low"))
        )
        val zones = listOf(
            SmartMoneyZone(1, 1.1020, 1.1000, "FVG", "BEARISH", "OPEN"),
            SmartMoneyZone(2, 1.1015, 1.0995, "OB", "BEARISH", "FRESH")
        )

        val result = MarketConfluenceAnalyzer().analyze(candles, levels, swings, zones)

        assertTrue(result.bearishScore >= 30)
        assertEquals(0, result.bullishScore)
    }

    @Test fun filledFvgAndInvalidOrderBlockDoNotAddPoints() {
        val candles = listOf(Candle(1.1000, 1.1010, 1.0990, 1.1008))
        val zones = listOf(
            SmartMoneyZone(1, 1.1020, 1.1000, "FVG", "BULLISH", "FILLED"),
            SmartMoneyZone(2, 1.1015, 1.0995, "OB", "BULLISH", "INVALID")
        )
        val result = MarketConfluenceAnalyzer().analyze(
            candles, PriceLevelSnapshot(), SwingStructureSnapshot(), zones
        )
        assertEquals(0, result.bullishScore)
        assertEquals(0, result.bearishScore)
    }

    @Test fun mitigatedFvgAndOrderBlockDoNotAddActiveConfluence() {
        val candles = listOf(Candle(1.1000, 1.1010, 1.0990, 1.1008))
        val zones = listOf(
            SmartMoneyZone(1, 1.1020, 1.1000, "FVG", "BULLISH", "MITIGATED"),
            SmartMoneyZone(2, 1.1015, 1.0995, "OB", "BULLISH", "MITIGATED")
        )
        val result = MarketConfluenceAnalyzer().analyze(
            candles, PriceLevelSnapshot(), SwingStructureSnapshot(), zones
        )
        assertEquals(0, result.bullishScore)
        assertEquals(0, result.bearishScore)
    }

    @Test fun emptyHistoryProducesZeroConfluence() {
        val result = MarketConfluenceAnalyzer().analyze(
            emptyList(), PriceLevelSnapshot(), SwingStructureSnapshot(), emptyList()
        )
        assertEquals(0, result.bullishScore)
        assertEquals(0, result.bearishScore)
    }
}
