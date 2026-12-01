package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceScaleCalibrationTest {
    @Test fun mapsNormalizedCandleToRealPrices() {
        val calibration = PriceScaleCalibration(1.1200, 1.0800, 0.0050)
        val c = calibration.toRealPrice(Candle(1.5, 1.8, 1.2, 1.7))
        assertEquals(1.1000, c.open, 0.000001)
        assertEquals(1.1120, c.high, 0.000001)
        assertEquals(1.0880, c.low, 0.000001)
        assertEquals(1.1080, c.close, 0.000001)
    }

    @Test fun roundNumberTouchCanBeDetectedWhenCalibrated() {
        val engine = PriceActionEngine(roundStep = 0.0050)
        val c = Candle(1.1010, 1.1020, 1.0990, 1.1008)
        val signal = engine.analyze(c, emptyList(), priceScaleCalibrated = true)
        assertTrue(signal.roundNumberEvent != "NOT CALIBRATED")
    }
}
