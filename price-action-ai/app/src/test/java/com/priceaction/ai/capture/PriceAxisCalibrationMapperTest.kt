package com.priceaction.ai.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceAxisCalibrationMapperTest {
    @Test fun fitsMultipleDescendingForexTicks() {
        val ticks=listOf(
            PriceAxisTick(1.1000,100),
            PriceAxisTick(1.0990,200),
            PriceAxisTick(1.0980,300)
        )
        val result=PriceAxisCalibrationMapper.fit(ticks,50,350)
        assertTrue(result!=null)
        assertEquals(1.1005,result!!.topPrice,0.0000001)
        assertEquals(1.0975,result.bottomPrice,0.0000001)
        assertEquals(3,result.tickCount)
    }

    @Test fun rejectsOnlyTwoTicks() {
        assertNull(PriceAxisCalibrationMapper.fit(listOf(
            PriceAxisTick(1.1000,100),PriceAxisTick(1.0990,200)
        ),50,250))
    }

    @Test fun rejectsNonMonotonicOcrValues() {
        assertNull(PriceAxisCalibrationMapper.fit(listOf(
            PriceAxisTick(1.1000,100),PriceAxisTick(1.0990,200),PriceAxisTick(1.0995,300)
        ),50,350))
    }

    @Test fun rejectsInconsistentTickSpacing() {
        assertNull(PriceAxisCalibrationMapper.fit(listOf(
            PriceAxisTick(1.1000,100),PriceAxisTick(1.0990,200),PriceAxisTick(1.0970,300)
        ),50,350))
    }
}
