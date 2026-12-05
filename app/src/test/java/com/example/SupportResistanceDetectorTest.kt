package com.example

import com.example.analysis.SupportResistanceDetector
import com.example.model.Candle
import com.example.model.ZoneType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportResistanceDetectorTest {

    private fun candle(index: Int, open: Double, high: Double, low: Double, close: Double) =
        Candle(index, open, high, low, close)

    @Test
    fun supportMustBeAConfirmedSwingLowWithAnUpwardReaction() {
        val candles = listOf(
            candle(0, 105.0, 106.0, 104.0, 105.0),
            candle(1, 105.0, 105.5, 103.5, 104.0),
            candle(2, 104.0, 104.5, 100.0, 101.0),
            candle(3, 101.0, 103.0, 100.8, 102.5),
            candle(4, 102.5, 105.0, 102.0, 104.5),
            candle(5, 104.5, 107.0, 104.0, 106.5),
            candle(6, 106.5, 108.0, 105.5, 107.5),
            candle(7, 107.5, 108.0, 106.0, 106.5),
            candle(8, 106.5, 107.0, 105.0, 105.5),
            candle(9, 105.5, 106.0, 104.5, 105.0),
        )

        val result = SupportResistanceDetector.detectZones(
            candles, currentPrice = 105.0, atr = 2.0
        )

        assertTrue(result.allZones.any {
            it.type == ZoneType.SUPPORT && it.price <= 100.01
        })
        assertFalse(result.allZones.any {
            it.type == ZoneType.SUPPORT && it.price in 102.0..104.0
        })
    }

    @Test
    fun resistanceMustBeAConfirmedSwingHighWithADownwardReaction() {
        val candles = listOf(
            candle(0, 95.0, 96.0, 94.0, 95.0),
            candle(1, 95.0, 97.0, 94.5, 96.5),
            candle(2, 96.5, 100.0, 96.0, 99.0),
            candle(3, 99.0, 99.2, 97.0, 97.5),
            candle(4, 97.5, 98.0, 95.0, 95.5),
            candle(5, 95.5, 96.0, 93.0, 94.0),
            candle(6, 94.0, 95.0, 92.0, 93.0),
            candle(7, 93.0, 94.0, 92.5, 93.5),
            candle(8, 93.5, 95.0, 93.0, 94.5),
            candle(9, 94.5, 96.0, 94.0, 95.0),
        )

        val result = SupportResistanceDetector.detectZones(
            candles, currentPrice = 95.0, atr = 2.0
        )

        assertTrue(result.allZones.any {
            it.type == ZoneType.RESISTANCE && it.price >= 99.99
        })
        assertFalse(result.allZones.any {
            it.type == ZoneType.RESISTANCE && it.price in 96.0..98.0
        })
    }

    @Test
    fun brokenSwingLevelIsNotKeptAsAnActiveZone() {
        val candles = listOf(
            candle(0, 105.0, 106.0, 104.0, 105.0),
            candle(1, 105.0, 105.5, 103.5, 104.0),
            candle(2, 104.0, 104.5, 100.0, 101.0),
            candle(3, 101.0, 103.0, 100.8, 102.5),
            candle(4, 102.5, 105.0, 102.0, 104.5),
            candle(5, 104.5, 107.0, 104.0, 106.5),
            candle(6, 106.5, 108.0, 105.5, 107.5),
            candle(7, 107.5, 108.0, 106.0, 106.5),
            candle(8, 106.5, 107.0, 105.0, 105.5),
            candle(9, 105.5, 106.0, 99.0, 99.5),
        )

        val result = SupportResistanceDetector.detectZones(
            candles, currentPrice = 99.5, atr = 2.0
        )

        assertFalse(result.allZones.any {
            it.type == ZoneType.SUPPORT && it.price in 99.9..100.1
        })
    }
}
