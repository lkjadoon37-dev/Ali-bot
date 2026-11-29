package com.example

import com.example.analysis.SignalConfirmationEngine
import com.example.analysis.SupportResistanceDetector
import com.example.analysis.TechnicalIndicatorEngine
import com.example.model.AnalyzerMode
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAction
import com.example.model.TrendDirection
import com.example.vision.FrameOcrParser
import com.example.vision.OcrTextElement
import com.example.vision.SampleChartGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyzerUnitTest {

  @Test
  fun `bullish support bounce scenario emits CALL strictly above 70 percent`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.BULLISH_SUPPORT_BOUNCE)
    val ocr =
      OcrFrameReading(
        pairName = "EUR/USD (OTC)",
        isOtc = true,
        currentPrice = candles.last().close,
        timeframeLabel = "M1",
        candleCountdown = "00:41",
        scalePoints = emptyList(),
        ocrClarityScore = 0.95,
        usedFallback = false,
        rawLabelsDetected = listOf("EUR/USD (OTC)", "M1"),
      )

    val result =
      SignalConfirmationEngine.evaluate(
        candles = candles,
        ocrReading = ocr,
        mode = AnalyzerMode.SAMPLE_SCENARIO,
        priceIsNormalizedFallback = false,
      )

    assertEquals(SignalAction.CALL, result.signal)
    assertEquals(TrendDirection.BULLISH, result.trend)
    assertTrue("Expected >70% confidence but got ${result.confidencePercent}", result.confidencePercent > 70)
    assertTrue(result.wickRejection.hasBullishLowerWick)
    assertNotNull(result.srSummary.strongSupport ?: result.srSummary.immediateSupport)
  }

  @Test
  fun `bearish resistance rejection scenario emits PUT strictly above 70 percent`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.BEARISH_RESISTANCE_REJECT)
    val ocr =
      OcrFrameReading(
        pairName = "GBP/JPY (OTC)",
        isOtc = true,
        currentPrice = candles.last().close,
        timeframeLabel = "M1",
        candleCountdown = "00:36",
        scalePoints = emptyList(),
        ocrClarityScore = 0.95,
        usedFallback = false,
        rawLabelsDetected = listOf("GBP/JPY (OTC)", "M1"),
      )

    val result =
      SignalConfirmationEngine.evaluate(
        candles = candles,
        ocrReading = ocr,
        mode = AnalyzerMode.SAMPLE_SCENARIO,
        priceIsNormalizedFallback = false,
      )

    assertEquals(SignalAction.PUT, result.signal)
    assertEquals(TrendDirection.BEARISH, result.trend)
    assertTrue("Expected >70% confidence but got ${result.confidencePercent}", result.confidencePercent > 70)
    assertTrue(result.wickRejection.hasBearishUpperWick)
    assertNotNull(result.srSummary.strongResistance ?: result.srSummary.immediateResistance)
  }

  @Test
  fun `choppy sideways consolidation and low ocr clarity both enforce WAIT rule`() {
    val choppyCandles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.CHOPPY_SIDEWAYS_WAIT)
    val clearOcr =
      OcrFrameReading(
        pairName = "USD/BRL (OTC)",
        isOtc = true,
        currentPrice = choppyCandles.last().close,
        timeframeLabel = "M1",
        candleCountdown = "00:29",
        scalePoints = emptyList(),
        ocrClarityScore = 0.9,
        usedFallback = false,
        rawLabelsDetected = emptyList(),
      )

    val choppyResult =
      SignalConfirmationEngine.evaluate(
        candles = choppyCandles,
        ocrReading = clearOcr,
        mode = AnalyzerMode.SAMPLE_SCENARIO,
        priceIsNormalizedFallback = false,
      )
    assertEquals(SignalAction.WAIT, choppyResult.signal)
    assertTrue(choppyResult.confidencePercent <= 70)

    val bullCandles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.BULLISH_SUPPORT_BOUNCE)
    val blurryOcr =
      clearOcr.copy(
        pairName = "PAIR N/A (Fallback)",
        ocrClarityScore = 0.25,
        usedFallback = true,
      )
    val fallbackResult =
      SignalConfirmationEngine.evaluate(
        candles = bullCandles,
        ocrReading = blurryOcr,
        mode = AnalyzerMode.OCR_FALLBACK,
        priceIsNormalizedFallback = true,
      )
    assertEquals(SignalAction.WAIT, fallbackResult.signal)
    assertTrue(fallbackResult.confidencePercent <= 70)
  }

  @Test
  fun `technical indicator engine computes valid EMA9, EMA21, Bollinger Bands, and S_R zones`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.BULLISH_SUPPORT_BOUNCE)
    val snapshot = TechnicalIndicatorEngine.analyze(candles)

    assertEquals(candles.size, snapshot.ema9Series.size)
    assertEquals(candles.size, snapshot.ema21Series.size)
    assertEquals(candles.size, snapshot.bbMiddleSeries.size)
    assertTrue(snapshot.bollinger.upper > snapshot.bollinger.middle)
    assertTrue(snapshot.bollinger.middle > snapshot.bollinger.lower)
    assertTrue(snapshot.volumeRatio > 1.15)

    val sr = SupportResistanceDetector.detectZones(candles, candles.last().close, snapshot.atr)
    assertTrue(sr.allZones.isNotEmpty())
  }

  @Test
  fun `ocr parser handles empty and valid elements safely without crashing`() {
    val parser = FrameOcrParser()
    val emptyFallback = parser.parseElements(emptyList(), imageWidth = 1080, imageHeight = 720)
    assertTrue(emptyFallback.usedFallback)
    assertEquals(0.0, emptyFallback.ocrClarityScore, 0.001)

    val valid =
      parser.parseElements(
        elements =
          listOf(
            OcrTextElement("EUR/USD (OTC)", null),
            OcrTextElement("M1 00:41", null),
            OcrTextElement(
    "1.08500",
    android.graphics.Rect(900, 300, 980, 330)
),
          ),
        imageWidth = 1080,
        imageHeight = 720,
      )
    assertEquals("EUR/USD (OTC)", valid.pairName)
    assertTrue(valid.isOtc)
    assertEquals("M1", valid.timeframeLabel)
    assertEquals("00:41", valid.candleCountdown)
    assertFalse(valid.currentPrice == null)
  }

  @Test
  fun `app destinations initialize all routes cleanly`() {
    val entries = com.example.ui.AppDestination.entries
    assertEquals(4, entries.size)
    entries.forEach { dest ->
      assertTrue(dest.route.isNotBlank())
    }
  }

  @Test
  fun `signal engine calculates EMA 9_21, Bollinger Bands, and Support_Resistance levels`() {
    val engine = com.example.analysis.SignalEngine()
    val candles = SampleChartGenerator.buildCandlesForScenario(SampleScenarioType.BULLISH_SUPPORT_BOUNCE)
    val closes = candles.map { it.close }

    val emaPair = engine.calculateEma9And21(closes)
    assertEquals(candles.size, emaPair.ema9.size)
    assertEquals(candles.size, emaPair.ema21.size)
    assertTrue(emaPair.ema9.last() > emaPair.ema21.last())

    val bb = engine.calculateBollingerBands(closes)
    assertEquals(candles.size, bb.upper.size)
    assertTrue(bb.latest.upper > bb.latest.middle)
    assertTrue(bb.latest.middle > bb.latest.lower)

    val sr = engine.calculateSupportResistance(candles, closes.last())
    assertTrue(sr.allZones.isNotEmpty())
    assertNotNull(sr.strongSupport ?: sr.immediateSupport)
  }
}
