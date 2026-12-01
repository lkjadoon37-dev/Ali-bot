package com.priceaction.ai.capture

import com.priceaction.ai.Candle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleDataQualityGateTest {
    private val gate=CandleDataQualityGate()
    @Test fun blocksTooFewCandles() {
        assertFalse(gate.validate(listOf(Candle(1.0,1.1,.9,1.05))).valid)
    }
    @Test fun acceptsAHealthyCandleBatch() {
        val candles=(0 until 10).map { i ->
            val base=1.0+i*.001
            Candle(base,base+.0008,base-.0002,base+.0005)
        }
        assertTrue(gate.validate(candles).valid)
    }
    @Test fun blocksFrozenRepeatedFrames() {
        val candle=Candle(1.0,1.1,.9,1.05)
        assertFalse(gate.validate(List(10){candle}).valid)
    }
}
