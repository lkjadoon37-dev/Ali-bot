package com.priceaction.ai.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayZoneBoundsTest {
    @Test fun clipsZoneToActivePlotBounds() {
        val clipped = clampOverlayZone(-20f, 120f, 10f, 100f)!!
        assertEquals(10f, clipped.top, 0f)
        assertEquals(100f, clipped.bottom, 0f)
    }

    @Test fun rejectsZoneFullyOutsidePlot() {
        assertNull(clampOverlayZone(-30f, 0f, 10f, 100f))
        assertNull(clampOverlayZone(110f, 140f, 10f, 100f))
    }

    @Test fun rejectsInvalidOrNonFiniteBounds() {
        assertNull(clampOverlayZone(10f, 20f, 30f, 20f))
        assertNull(clampOverlayZone(Float.NaN, 20f, 0f, 100f))
    }
}
