package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMoneyConceptAnalyzerTest {
    @Test fun detectsBullishThreeCandleFairValueGap() {
        val candles = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0015, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.0025, 1.0042)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.any { it.kind == "FVG" && it.direction == "BULLISH" })
    }

    @Test fun detectsOrderBlockOnlyAfterDisplacementBreak() {
        val candles = listOf(
            Candle(1.1000, 1.1010, 1.0995, 1.1005),
            Candle(1.1005, 1.1012, 1.1000, 1.1008),
            Candle(1.1008, 1.1030, 1.1004, 1.1010),
            Candle(1.1010, 1.1014, 1.1005, 1.1008),
            Candle(1.1008, 1.1010, 1.0998, 1.1000),
            Candle(1.1000, 1.1008, 1.0999, 1.1005),
            Candle(1.1005, 1.1040, 1.1004, 1.1038),
            Candle(1.1038, 1.1042, 1.1034, 1.1040)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.any { it.kind == "OB" && it.direction == "BULLISH" })
    }

    @Test fun largeCandleWithoutConfirmedStructureBreakDoesNotCreateFvgOrOb() {
        val candles = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0012, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.0025, 1.0042)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.none { it.kind == "FVG" || it.kind == "OB" })
    }

    @Test fun tinyThreeCandleGapDoesNotQualifyAsFvg() {
        val candles = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0012, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.00115, 1.0042)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.none { it.kind == "FVG" && it.direction == "BULLISH" })
    }

    @Test fun returnsNoZonesForInsufficientHistory() {
        assertTrue(SmartMoneyConceptAnalyzer().analyze(
            listOf(Candle(1.0, 1.1, 0.9, 1.05))
        ).isEmpty())
    }

    @Test fun doesNotCreateFvgWhenTheOuterWicksOverlap() {
        val candles = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0012, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.0009, 1.0042)
        )
        val zones = SmartMoneyConceptAnalyzer().analyze(candles)
        assertTrue(zones.none { it.kind == "FVG" && it.direction == "BULLISH" })
    }

    @Test fun aFullyFilledFvgIsPermanentlyRemovedEvenAfterPriceRecovers() {
        val base = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0015, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.0025, 1.0042)
        )
        val analyzer = SmartMoneyConceptAnalyzer()
        val zone = analyzer.analyze(base).first { it.kind == "FVG" && it.direction == "BULLISH" }
        assertTrue(zone.validationReason.startsWith("Valid:"))
        val afterBreakAndRecovery = base + listOf(
            Candle(1.0030, 1.0032, 1.0010, 1.0011),
            Candle(1.0011, 1.0048, 1.0010, 1.0045)
        )
        assertTrue(analyzer.analyze(afterBreakAndRecovery).none {
            it.kind == "FVG" && it.startIndex == zone.startIndex
        })
    }

    @Test fun aBrokenOrderBlockDoesNotReactivateAfterPriceReturnsAboveIt() {
        val base = listOf(
            Candle(1.1000, 1.1010, 1.0995, 1.1005),
            Candle(1.1005, 1.1012, 1.1000, 1.1008),
            Candle(1.1008, 1.1030, 1.1004, 1.1010),
            Candle(1.1010, 1.1014, 1.1005, 1.1008),
            Candle(1.1008, 1.1010, 1.0998, 1.1000),
            Candle(1.1000, 1.1008, 1.0999, 1.1005),
            Candle(1.1005, 1.1040, 1.1004, 1.1038),
            Candle(1.1038, 1.1042, 1.1034, 1.1040)
        )
        val analyzer = SmartMoneyConceptAnalyzer()
        val zone = analyzer.analyze(base).first { it.kind == "OB" && it.direction == "BULLISH" }
        assertTrue(zone.validationReason.startsWith("Valid:"))
        val afterBreakAndRecovery = base + listOf(
            Candle(1.1000, 1.1002, zone.bottomPrice - 0.0002, zone.bottomPrice - 0.0001),
            Candle(1.1000, 1.1050, 1.0999, 1.1045)
        )
        assertTrue(analyzer.analyze(afterBreakAndRecovery).none {
            it.kind == "OB" && it.startIndex == zone.startIndex
        })
    }

    @Test fun partialFvgMitigationRemainsValidWithAnExplicitReason() {
        val base = listOf(
            Candle(1.0000, 1.0010, 0.9998, 1.0005),
            Candle(1.0005, 1.0011, 1.0002, 1.0008),
            Candle(1.0008, 1.0015, 1.0004, 1.0009),
            Candle(1.0009, 1.0011, 1.0003, 1.0006),
            Candle(1.0006, 1.0010, 1.0002, 1.0007),
            Candle(1.0007, 1.0012, 1.0005, 1.0010),
            Candle(1.0010, 1.0040, 1.0009, 1.0039),
            Candle(1.0040, 1.0045, 1.0025, 1.0042),
            Candle(1.0038, 1.0040, 1.0018, 1.0030)
        )
        val zone = SmartMoneyConceptAnalyzer().analyze(base).firstOrNull {
            it.kind == "FVG" && it.direction == "BULLISH"
        }
        assertTrue(zone != null && zone.status == "MITIGATED")
        assertTrue(zone!!.validationReason.startsWith("Valid: partial mitigation"))
    }

}
