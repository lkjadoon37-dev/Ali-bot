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
}
