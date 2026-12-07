package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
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

    @Test fun fitsScaleFromMultipleRightAxisLabels() {
        val calibration = PriceScaleCalibration.fromAxisLabels(
            listOf(
                AxisPricePoint(100.0, 0.83580),
                AxisPricePoint(200.0, 0.83560),
                AxisPricePoint(300.0, 0.83540)
            ),
            chartTopY = 80.0,
            chartBottomY = 320.0,
            roundStep = 0.0005
        )
        assertTrue(calibration != null)
        assertEquals(0.83584, calibration!!.topPrice, 0.0000001)
        assertEquals(0.83536, calibration.bottomPrice, 0.0000001)
    }

    @Test fun rejectsAxisLabelsWithWrongVerticalPriceDirection() {
        val calibration = PriceScaleCalibration.fromAxisLabels(
            listOf(AxisPricePoint(100.0, 0.83540), AxisPricePoint(200.0, 0.83560)),
            80.0, 220.0, 0.0005
        )
        assertTrue(calibration == null)
    }


    @Test fun rejectsNonMonotonicOcrAxisLabelsInsteadOfFittingWrongScale() {
        val calibration = PriceScaleCalibration.fromAxisLabels(
            listOf(
                AxisPricePoint(100.0, 1.9880),
                AxisPricePoint(200.0, 1.9870),
                AxisPricePoint(300.0, 1.2173),
                AxisPricePoint(400.0, 1.9850)
            ),
            chartTopY = 80.0,
            chartBottomY = 420.0,
            roundStep = 0.0005
        )
        assertTrue(calibration == null)
    }

    @Test fun roundNumberTouchCanBeDetectedWhenCalibrated() {
        val engine = PriceActionEngine(roundStep = 0.0050)
        val c = Candle(1.1010, 1.1020, 1.0990, 1.1008)
        val signal = engine.analyze(c, emptyList(), priceScaleCalibrated = true)
        assertTrue(signal.roundNumberEvent != "NOT CALIBRATED")
    }
}

class PriceScaleCoordinateMappingTest {
    @Test fun yToPriceAndPriceToYUseRealTickCoordinates() {
        val calibration = PriceScaleCalibration.fromAxisLabels(
            listOf(
                AxisPricePoint(100.0, 0.83580),
                AxisPricePoint(200.0, 0.83560),
                AxisPricePoint(300.0, 0.83540)
            ),
            chartTopY = 80.0,
            chartBottomY = 320.0,
            roundStep = 0.0001
        )!!
        assertEquals(0.83570, calibration.priceAtY(150.0)!!, 1e-8)
        assertEquals(150.0, calibration.yAtPrice(0.83570)!!, 1e-6)
    }

    @Test fun mappingFallsBackToChartBoundsWithoutNanOrInfinity() {
        val calibration = PriceScaleCalibration(
            topPrice = 1.2,
            bottomPrice = 1.0,
            roundStep = 0.01,
            chartTopY = 100.0,
            chartBottomY = 300.0
        )
        assertEquals(1.1, calibration.priceAtY(200.0)!!, 1e-9)
        assertEquals(200.0, calibration.yAtPrice(1.1)!!, 1e-9)
        assertTrue(calibration.priceAtY(Double.NaN) == null)
        assertTrue(calibration.yAtPrice(Double.POSITIVE_INFINITY) == null)
    }

    @Test fun invalidCalibrationReturnsNullInsteadOfNonFiniteValues() {
        val calibration = PriceScaleCalibration(1.0, 1.0, 0.0)
        assertTrue(calibration.priceAtY(150.0) == null)
        assertTrue(calibration.yAtPrice(1.0) == null)
    }

    @Test fun candleConversionUsesSamePiecewiseTicksAsOverlay() {
        val ticks = listOf(
            AxisPricePoint(100.0, 0.79100),
            AxisPricePoint(460.0, 0.78900),
            AxisPricePoint(568.0, 0.78800),
            AxisPricePoint(663.0, 0.78700)
        )
        val calibration = PriceScaleCalibration.fromAxisLabels(
            ticks, chartTopY = 100.0, chartBottomY = 663.0, roundStep = 0.0001
        )!!
        val normalizedY = 2.0 - (568.0 - 100.0) / (663.0 - 100.0)
        val candle = calibration.toRealPrice(
            Candle(normalizedY, normalizedY + 0.0001, normalizedY - 0.0001, normalizedY)
        )
        assertEquals(0.78800, candle.close, 1e-8)
        assertEquals(0.78800, calibration.priceAtY(568.0)!!, 1e-8)
    }
}
