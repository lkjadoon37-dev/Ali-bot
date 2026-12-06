
package com.example

import com.example.analysis.SignalConfirmationEngine
import com.example.analysis.SignalEngine
import com.example.analysis.SupportResistanceDetector
import com.example.analysis.TechnicalIndicatorEngine
import com.example.model.AnalyzerMode
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAction
import com.example.model.TrendDirection
import com.example.vision.FrameOcrParser
import com.example.vision.OcrBoundingBox
import com.example.vision.OcrTextElement
import com.example.vision.SampleChartGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class AnalyzerUnitTest {

  @Test
  fun `bullish support bounce scenario emits CALL strictly above 70 percent`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    val ocr = OcrFrameReading(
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

    val result = SignalConfirmationEngine.evaluate(
      candles = candles,
      ocrReading = ocr,
      mode = AnalyzerMode.SAMPLE_SCENARIO,
      priceIsNormalizedFallback = false,
    )

    assertEquals(SignalAction.CALL, result.signal)
    assertEquals(TrendDirection.BULLISH, result.trend)
    assertTrue(
      "Expected >70% confidence but got ${result.confidencePercent}",
      result.confidencePercent > 70
    )
    assertEquals(117, result.criteria.sumOf { it.maxScore })
    assertEquals(
      (result.criteria.sumOf { it.scoreEarned } * 100.0 /
        result.criteria.sumOf { it.maxScore }).roundToInt(),
      result.confidencePercent
    )
    assertTrue(result.wickRejection.hasBullishLowerWick)
    assertNotNull(
      result.srSummary.strongSupport
        ?: result.srSummary.immediateSupport
    )
  }

  @Test
  fun `bearish resistance rejection scenario emits PUT strictly above 70 percent`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BEARISH_RESISTANCE_REJECT
    )

    val ocr = OcrFrameReading(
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

    val result = SignalConfirmationEngine.evaluate(
      candles = candles,
      ocrReading = ocr,
      mode = AnalyzerMode.SAMPLE_SCENARIO,
      priceIsNormalizedFallback = false,
    )

    assertEquals(SignalAction.PUT, result.signal)
    assertEquals(TrendDirection.BEARISH, result.trend)
    assertTrue(
      "Expected >70% confidence but got ${result.confidencePercent}",
      result.confidencePercent > 70
    )
    assertEquals(117, result.criteria.sumOf { it.maxScore })
    assertEquals(
      (result.criteria.sumOf { it.scoreEarned } * 100.0 /
        result.criteria.sumOf { it.maxScore }).roundToInt(),
      result.confidencePercent
    )
    assertTrue(result.wickRejection.hasBearishUpperWick)
    assertNotNull(
      result.srSummary.strongResistance
        ?: result.srSummary.immediateResistance
    )
  }

  @Test
  fun `choppy sideways consolidation and low ocr clarity both enforce WAIT rule`() {
    val choppyCandles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.CHOPPY_SIDEWAYS_WAIT
    )

    val clearOcr = OcrFrameReading(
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

    val choppyResult = SignalConfirmationEngine.evaluate(
      candles = choppyCandles,
      ocrReading = clearOcr,
      mode = AnalyzerMode.SAMPLE_SCENARIO,
      priceIsNormalizedFallback = false,
    )

    assertEquals(SignalAction.WAIT, choppyResult.signal)
    assertTrue(choppyResult.confidencePercent <= 70)

    val bullCandles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    val blurryOcr = clearOcr.copy(
      pairName = "PAIR N/A (Fallback)",
      ocrClarityScore = 0.25,
      usedFallback = true,
    )

    val fallbackResult = SignalConfirmationEngine.evaluate(
      candles = bullCandles,
      ocrReading = blurryOcr,
      mode = AnalyzerMode.OCR_FALLBACK,
      priceIsNormalizedFallback = true,
    )

    assertEquals(SignalAction.WAIT, fallbackResult.signal)
    assertTrue(fallbackResult.confidencePercent <= 70)
  }

  @Test
  fun `technical indicator engine computes EMA RSI MACD and SR zones`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    val snapshot = TechnicalIndicatorEngine.analyze(candles)

    assertEquals(candles.size, snapshot.ema9Series.size)
    assertEquals(candles.size, snapshot.ema21Series.size)
    assertTrue(snapshot.ema50Series.isEmpty())

    assertTrue(snapshot.rsi14 in 0.0..100.0)
    assertTrue(snapshot.macdLine.isFinite())
    assertTrue(snapshot.macdSignal.isFinite())
    assertTrue(snapshot.macdHistogram.isFinite())

    val sr = SupportResistanceDetector.detectZones(
      candles,
      candles.last().close,
      snapshot.atr
    )

    assertTrue(sr.allZones.isNotEmpty())
  }

  @Test
  fun `live SMC and reversal engines are not blocked by 25 candle or timer gate`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    ).takeLast(12)

    val ocr = OcrFrameReading(
      pairName = "EUR/USD",
      isOtc = false,
      currentPrice = candles.last().close,
      timeframeLabel = "M1",
      candleCountdown = "00:45",
      scalePoints = emptyList(),
      ocrClarityScore = 0.95,
      usedFallback = false,
      rawLabelsDetected = listOf("EUR/USD", "M1"),
    )

    val result = SignalEngine().evaluateFrame(
      candles = candles,
      ocrReading = ocr,
      mode = AnalyzerMode.LIVE_SCREEN_SCAN,
      priceIsNormalizedFallback = false,
    )

    assertTrue("SMC must not be blocked by the old 25-candle gate", !result.smcDecisionSummary.contains("25 reliable"))
    assertTrue("SMC must return its own structure analysis", result.smcStructure.isNotBlank())
    assertTrue("12 reliable candles should pass the reversal data gate", result.reversalPhase != "DATA REQUIRED")
    assertTrue("Reversal engine should return its own analysis", result.reversalSummary.isNotBlank())
  }

  @Test
  fun `SMC and reversal remain independent when indicator OCR input is fallback`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    ).takeLast(12)

    val fallbackOcr = OcrFrameReading(
      pairName = "PAIR N/A",
      isOtc = false,
      currentPrice = candles.last().close,
      timeframeLabel = "M1",
      candleCountdown = null,
      scalePoints = emptyList(),
      ocrClarityScore = 0.15,
      usedFallback = true,
      rawLabelsDetected = emptyList(),
    )

    val result = SignalEngine().evaluateFrame(
      candles = candles,
      ocrReading = fallbackOcr,
      mode = AnalyzerMode.OCR_FALLBACK,
      priceIsNormalizedFallback = true,
    )

    assertEquals("Indicator engine must retain its own fallback protection", SignalAction.WAIT, result.signal)
    assertTrue("SMC must run from valid OHLC even when OCR price labels fail", result.smcStructure.isNotBlank())
    assertFalse("SMC must not inherit the indicator's 25-candle/OCR gate", result.smcDecisionSummary.contains("Need 12 valid OHLC"))
    assertTrue("Reversal must run independently from valid OHLC", result.reversalPhase != "DATA REQUIRED")
    assertTrue("Reversal engine must return a diagnostic", result.reversalSummary.isNotBlank())
  }

  private fun parserElementsWithActiveTimer(): List<OcrTextElement> {
    return listOf(
      OcrTextElement("EUR/USD (OTC)", null),
      OcrTextElement("M1", null),
      OcrTextElement(
        "00:41",
        OcrBoundingBox(820, 300, 870, 330)
      ),
      OcrTextElement(
        "1.08500",
        OcrBoundingBox(900, 300, 980, 330)
      ),
    )
  }

  @Test
  fun `parser reads timer beside active current price badge`() {
    val parser = FrameOcrParser()

    val result = parser.parseElements(
      elements = parserElementsWithActiveTimer(),
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertEquals("EUR/USD", result.pairName.removeSuffix(" (OTC)"))
    assertTrue(result.isOtc)
    assertEquals("M1", result.timeframeLabel)
    assertEquals("OCR diagnostic: price=${result.currentPrice}, labels=${result.rawLabelsDetected}, timeframe=${result.timeframeLabel}", "00:41", result.candleCountdown)
    assertEquals(1.08500, result.currentPrice!!, 0.000001)
    assertFalse(result.usedFallback)
  }

  @Test
  fun `parser ignores live clock chart axis expiry and end of trade time`() {
    val parser = FrameOcrParser()

    val elements = listOf(
      OcrTextElement("EUR/USD (OTC)", null),
      OcrTextElement("M1", null),
      OcrTextElement(
        "20:08:27 UTC+4",
        OcrBoundingBox(10, 20, 180, 48)
      ),
      OcrTextElement("19:52", OcrBoundingBox(100, 675, 150, 700)),
      OcrTextElement("20:00", OcrBoundingBox(300, 675, 350, 700)),
      OcrTextElement("20:08", OcrBoundingBox(500, 675, 550, 700)),
      OcrTextElement("20:16", OcrBoundingBox(700, 675, 750, 700)),
      OcrTextElement(
        "20:10",
        OcrBoundingBox(20, 590, 100, 620)
      ),
      OcrTextElement(
        "01:32",
        OcrBoundingBox(500, 100, 560, 130)
      ),
      OcrTextElement(
        "1.08500",
        OcrBoundingBox(900, 300, 980, 330)
      ),
    )

    val result = parser.parseElements(
      elements = elements,
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertNull(
      "Unrelated screen times must not become candle countdown",
      result.candleCountdown
    )
  }

  @Test
  fun `parser returns WAIT-ready null countdown when active timer is missing`() {
    val parser = FrameOcrParser()

    val result = parser.parseElements(
      elements = listOf(
        OcrTextElement("EUR/USD (OTC)", null),
        OcrTextElement("M1", null),
        OcrTextElement(
          "20:08:27",
          OcrBoundingBox(10, 20, 150, 48)
        ),
        OcrTextElement(
          "1.08500",
          OcrBoundingBox(900, 300, 980, 330)
        ),
      ),
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertNull(result.candleCountdown)
  }

  @Test
  fun `signal window allows 59 and 32 seconds but rejects 31 seconds`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    fun evaluateAt(countdown: String?): SignalAction {
      val ocr = OcrFrameReading(
        pairName = "WINDOW-TEST-PAIR",
        isOtc = false,
        currentPrice = candles.last().close,
        timeframeLabel = "M1",
        candleCountdown = countdown,
        scalePoints = emptyList(),
        ocrClarityScore = 0.95,
        usedFallback = false,
        rawLabelsDetected = listOf("WINDOW-TEST-PAIR", "M1"),
      )

      return SignalConfirmationEngine.evaluate(
        candles = candles,
        ocrReading = ocr,
        mode = AnalyzerMode.SAMPLE_SCENARIO,
        priceIsNormalizedFallback = false,
      ).signal
    }

    assertEquals(SignalAction.CALL, evaluateAt("00:59"))
    assertEquals(SignalAction.CALL, evaluateAt("00:32"))
    assertEquals(SignalAction.WAIT, evaluateAt("00:31"))
    assertEquals(
      "Missing timer OCR must not block an otherwise validated M1 setup",
      SignalAction.CALL,
      evaluateAt(null)
    )
  }

  @Test
  fun `invalid clock and expiry formats are rejected as countdown`() {
    val parser = FrameOcrParser()

    val result = parser.parseElements(
      elements = listOf(
        OcrTextElement("EUR/USD (OTC)", null),
        OcrTextElement("M1", null),
        OcrTextElement(
          "20:08:27",
          OcrBoundingBox(10, 20, 180, 48)
        ),
        OcrTextElement(
          "20:10",
          OcrBoundingBox(20, 590, 100, 620)
        ),
        OcrTextElement(
          "1.08500",
          OcrBoundingBox(900, 300, 980, 330)
        ),
      ),
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertNull(result.candleCountdown)
  }

  @Test
  fun `ocr parser handles empty elements safely without crashing`() {
    val parser = FrameOcrParser()

    val emptyFallback = parser.parseElements(
      emptyList(),
      imageWidth = 1080,
      imageHeight = 720
    )

    assertTrue(emptyFallback.usedFallback)
    assertEquals(0.0, emptyFallback.ocrClarityScore, 0.001)
    assertNull(emptyFallback.candleCountdown)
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
  fun `signal engine calculates EMA 9 21 and Support Resistance levels`() {
    val engine = SignalEngine()

    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    val closes = candles.map { it.close }

    val emaPair = engine.calculateEma9And21(closes)

    assertEquals(candles.size, emaPair.ema9.size)
    assertEquals(candles.size, emaPair.ema21.size)
    assertTrue(emaPair.ema9.last() > emaPair.ema21.last())

    val ema50 = engine.calculateEma(closes, 50)
    assertEquals(candles.size, ema50.size)

    val sr = engine.calculateSupportResistance(
      candles,
      closes.last()
    )

    assertTrue(sr.allZones.isNotEmpty())
    assertNotNull(sr.strongSupport ?: sr.immediateSupport)
  }


  @Test
  fun `parser recognizes common M1 timeframe OCR variants`() {
    val parser = FrameOcrParser()

    val variants = listOf("M1", "1M", "1 min", "1 minute", "1m")
    variants.forEach { label ->
      val result = parser.parseElements(
        elements = listOf(
          OcrTextElement(
            label,
            OcrBoundingBox(120, 120, 220, 150)
          )
        ),
        imageWidth = 1080,
        imageHeight = 720,
      )
      assertEquals("Failed to recognize timeframe label: $label", "M1", result.timeframeLabel)
    }
  }

  @Test
  fun `parser rejects active price OCR that conflicts with visible price scale`() {
    val parser = FrameOcrParser()
    val result = parser.parseElements(
      elements = listOf(
        OcrTextElement("GBP/NZD (OTC)", OcrBoundingBox(30, 80, 180, 110)),
        OcrTextElement("M1", OcrBoundingBox(220, 80, 270, 110)),
        OcrTextElement("1.92000", OcrBoundingBox(900, 180, 980, 205)),
        OcrTextElement("1.91500", OcrBoundingBox(900, 260, 980, 285)),
        OcrTextElement("11.911800", OcrBoundingBox(900, 300, 1000, 330)),
        OcrTextElement("1.91000", OcrBoundingBox(900, 340, 980, 365)),
      ),
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertNull("Out-of-scale OCR price must not be accepted", result.currentPrice)
    assertTrue("Valid price-axis ticks should remain available", result.scalePoints.size >= 2)
  }

}

// CI rebuild trigger: no test behavior changed.
