package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceLevelAnalyzerZoneTest {
    @Test fun twoSwingTouchesCreateAClusteredSupportZone() {
        val candles = mutableListOf<Candle>()
        repeat(18) { index ->
            candles += if (index == 4 || index == 10) {
                Candle(1.0010, 1.0016, 1.0000, 1.0015)
            } else {
                Candle(1.0012, 1.0020, 1.0008, 1.0016)
            }
        }
        val result = PriceLevelAnalyzer().analyze(candles)
        assertNotNull(result.supportPrice)
        assertTrue(result.supportTouches >= 2)
        assertTrue(result.supportStrength <= 60)
        assertNotNull(result.supportLower)
        assertNotNull(result.supportUpper)
        assertTrue(abs(result.supportLower!! - result.supportPrice!!) < 1e-8)
        assertTrue(result.supportUpper!! > result.supportPrice!!)
        assertNotNull(result.supportZone)
        assertTrue(result.supportZone!!.touchCount >= 2)
        assertTrue(result.supportZone!!.distanceFromCurrentPrice >= 0.0)
        assertTrue(abs(result.supportZone!!.bottomPrice - result.supportZone!!.centerPrice) < 1e-8)
        assertTrue(result.supportZone!!.topPrice > result.supportZone!!.centerPrice)
    }

    @Test fun twoSwingTouchesCreateAClusteredResistanceZone() {
        val candles = mutableListOf<Candle>()
        repeat(18) { index ->
            candles += if (index == 4 || index == 10) {
                Candle(1.0010, 1.0030, 1.0008, 1.0009)
            } else {
                Candle(1.0008, 1.0020, 1.0000, 1.0012)
            }
        }
        val result = PriceLevelAnalyzer().analyze(candles)
        assertNotNull(result.resistancePrice)
        assertTrue(result.resistanceTouches >= 2)
        assertTrue(result.resistanceStrength <= 60)
        assertNotNull(result.resistanceLower)
        assertNotNull(result.resistanceUpper)
        assertTrue(result.resistanceLower!! < result.resistancePrice!!)
        assertTrue(abs(result.resistanceUpper!! - result.resistancePrice!!) < 1e-8)
        assertNotNull(result.resistanceZone)
        assertTrue(result.resistanceZone!!.touchCount >= 2)
        assertTrue(result.resistanceZone!!.distanceFromCurrentPrice >= 0.0)
        assertTrue(abs(result.resistanceZone!!.topPrice - result.resistanceZone!!.centerPrice) < 1e-8)
        assertTrue(result.resistanceZone!!.bottomPrice < result.resistanceZone!!.centerPrice)
    }


    @Test fun brokenSupportStaysInactiveAfterPriceRecovers() {
        val base = mutableListOf<Candle>()
        repeat(18) { index ->
            base += if (index == 4 || index == 10) Candle(1.0010, 1.0016, 1.0000, 1.0015)
            else Candle(1.0012, 1.0020, 1.0008, 1.0016)
        }
        val oldSupport = PriceLevelAnalyzer().analyze(base).supportZone!!
        val afterBreakAndRecovery = base + listOf(
            Candle(1.0001, 1.0002, 0.9995, 0.9997),
            Candle(0.9997, 0.9999, 0.9993, 0.9995),
            Candle(0.9995, 1.0012, 0.9994, 1.0010),
            Candle(1.0010, 1.0015, 1.0008, 1.0012),
            Candle(1.0012, 1.0018, 1.0010, 1.0016)
        )
        val result = PriceLevelAnalyzer().analyze(afterBreakAndRecovery)
        assertTrue(result.supportZones.none { abs(it.centerPrice - oldSupport.centerPrice) < 0.0005 })
        assertTrue(result.supportBreakConfirmed)
    }

    @Test fun brokenResistanceStaysInactiveAfterPriceFallsBack() {
        val base = mutableListOf<Candle>()
        repeat(18) { index ->
            base += if (index == 4 || index == 10) Candle(1.0010, 1.0030, 1.0008, 1.0009)
            else Candle(1.0008, 1.0020, 1.0000, 1.0012)
        }
        val oldResistance = PriceLevelAnalyzer().analyze(base).resistanceZone!!
        val afterBreakAndPullback = base + listOf(
            Candle(1.0028, 1.0038, 1.0027, 1.0036),
            Candle(1.0036, 1.0040, 1.0035, 1.0038),
            Candle(1.0038, 1.0040, 1.0010, 1.0012),
            Candle(1.0012, 1.0015, 1.0008, 1.0010),
            Candle(1.0010, 1.0014, 1.0007, 1.0011)
        )
        val result = PriceLevelAnalyzer().analyze(afterBreakAndPullback)
        assertTrue(result.resistanceZones.none { abs(it.centerPrice - oldResistance.centerPrice) < 0.0005 })
        assertTrue(result.resistanceBreakConfirmed)
    }

    @Test fun aWickThroughSupportWithoutTwoClosesDoesNotInvalidateIt() {
        val base = mutableListOf<Candle>()
        repeat(18) { index ->
            base += if (index == 4 || index == 10) Candle(1.0010, 1.0016, 1.0000, 1.0015)
            else Candle(1.0012, 1.0020, 1.0008, 1.0016)
        }
        val oldSupport = PriceLevelAnalyzer().analyze(base).supportZone!!
        val withWickOnly = base + listOf(
            Candle(1.0015, 1.0018, oldSupport.bottomPrice - 0.0003, 1.0014),
            Candle(1.0014, 1.0019, 1.0012, 1.0017)
        )
        val result = PriceLevelAnalyzer().analyze(withWickOnly)
        assertTrue(result.supportZones.any { abs(it.centerPrice - oldSupport.centerPrice) < 0.0005 })
        assertTrue(!result.supportBreakConfirmed)
    }
}
