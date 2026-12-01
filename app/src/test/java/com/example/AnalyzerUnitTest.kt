
package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.example.analysis.SignalConfirmationEngine
import com.example.analysis.SignalEngine
import com.example.analysis.SmartMoneySignalEngine
import com.example.analysis.ReversalDetectionEngine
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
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
    assertFalse("SMC must not be mixed into indicator confirmation rows",
      result.criteria.any { it.name.startsWith("SMC:") })
    assertNotNull(result.smcSignal)
    assertTrue(
      "Expected >70% confidence but got ${result.confidencePercent}",
      result.confidencePercent > 70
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
  fun `12 completed candles are not rejected by the old 50-candle gate`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    ).takeLast(12)

    val ocr = OcrFrameReading(
      pairName = "EUR/USD (OTC)",
      isOtc = true,
      currentPrice = candles.last().close,
      timeframeLabel = "M1",
      candleCountdown = "00:30",
      scalePoints = emptyList(),
      ocrClarityScore = 0.95,
      usedFallback = false,
      rawLabelsDetected = listOf("EUR/USD (OTC)", "M1"),
    )

    val result = SignalConfirmationEngine.evaluate(
      candles = candles,
      ocrReading = ocr,
      mode = AnalyzerMode.LIVE_SCREEN_SCAN,
      priceIsNormalizedFallback = false,
    )

    assertFalse(result.decisionSummary.contains("Need at least 50"))
    assertFalse(result.decisionSummary.contains("50 reliable screen candles"))
  }

  @Test
  fun `technical indicator engine computes EMA RSI MACD and SR zones`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    val snapshot = TechnicalIndicatorEngine.analyze(candles)

    assertEquals(candles.size, snapshot.ema9Series.size)
    assertEquals(candles.size, snapshot.ema21Series.size)
    assertEquals(candles.size, snapshot.ema50Series.size)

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
  fun `independent SMC engine returns WAIT when candle history is insufficient`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    ).take(5)

    val result = SmartMoneySignalEngine.evaluate(
      candles = candles,
      reliableInput = true,
    )

    assertEquals(SignalAction.WAIT, result.signal)
    assertEquals(0, result.strengthPercent)
    assertTrue(result.explanation.contains("reliable completed candles"))
  }

  @Test
  fun `reversal engine waits when candle history is insufficient`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    ).take(10)
    val indicators = TechnicalIndicatorEngine.analyze(
      SampleChartGenerator.buildCandlesForScenario(
        SampleScenarioType.BULLISH_SUPPORT_BOUNCE
      )
    )
    val result = ReversalDetectionEngine.evaluate(
      candles = candles,
      indicators = indicators,
      reliableInput = true,
    )
    assertEquals(SignalAction.WAIT, result.signal)
    assertEquals("INSUFFICIENT DATA", result.phase)
    assertEquals(0, result.confidencePercent)
  }

  @Test
  fun `reversal engine confirms bullish sweep and engulfing reversal independently`() {
    val candles = buildList {
      repeat(18) { i ->
        val open = 100.0 - i
        add(com.example.model.Candle(
          index = i,
          open = open,
          high = open + 1.0,
          low = open - 2.0,
          close = open - 1.0,
        ))
      }
      add(com.example.model.Candle(
        index = 18, open = 82.0, high = 83.0, low = 80.0, close = 81.0
      ))
      add(com.example.model.Candle(
        index = 19, open = 80.5, high = 85.0, low = 79.5, close = 84.0
      ))
    }
    val indicators = TechnicalIndicatorEngine.analyze(candles)
    val result = ReversalDetectionEngine.evaluate(
      candles = candles,
      indicators = indicators,
      reliableInput = true,
    )
    assertEquals(SignalAction.CALL, result.signal)
    assertEquals("CONFIRMED REVERSAL", result.phase)
    assertTrue(result.evidence.any { it.contains("liquidity sweep") })
    assertTrue(result.evidence.any { it.contains("engulfing") })
  }

  private fun parserElementsWithActiveTimer(): List<OcrTextElement> {
    return listOf(
      OcrTextElement("EUR/USD (OTC)", null),
      OcrTextElement("M1", null),
      OcrTextElement(
        "00:41",
        Rect(820, 300, 870, 330)
      ),
      OcrTextElement(
        "1.08500",
        Rect(900, 300, 980, 330)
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
    assertEquals("00:41", result.candleCountdown)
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
        Rect(10, 20, 180, 48)
      ),
      OcrTextElement("19:52", Rect(100, 675, 150, 700)),
      OcrTextElement("20:00", Rect(300, 675, 350, 700)),
      OcrTextElement("20:08", Rect(500, 675, 550, 700)),
      OcrTextElement("20:16", Rect(700, 675, 750, 700)),
      OcrTextElement(
        "20:10",
        Rect(20, 590, 100, 620)
      ),
      OcrTextElement(
        "01:32",
        Rect(500, 100, 560, 130)
      ),
      OcrTextElement(
        "1.08500",
        Rect(900, 300, 980, 330)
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
          Rect(10, 20, 150, 48)
        ),
        OcrTextElement(
          "1.08500",
          Rect(900, 300, 980, 330)
        ),
      ),
      imageWidth = 1080,
      imageHeight = 720,
    )

    assertNull(result.candleCountdown)
  }

  @Test
  fun `countdown value does not block otherwise valid signal evaluation`() {
    val candles = SampleChartGenerator.buildCandlesForScenario(
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE
    )

    fun evaluateAt(countdown: String): SignalAction {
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
    assertEquals(SignalAction.CALL, evaluateAt("00:31"))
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
          Rect(10, 20, 180, 48)
        ),
        OcrTextElement(
          "20:10",
          Rect(20, 590, 100, 620)
        ),
        OcrTextElement(
          "1.08500",
          Rect(900, 300, 980, 330)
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
  fun `parser reads green active price badge and rejects out of scale OCR value`() {
    val bitmap = Bitmap.createBitmap(1080, 720, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(19, 25, 38))
    val badgeColor = Color.rgb(0, 175, 100)
    for (y in 270 until 341) {
      for (x in 860 until 1051) {
        bitmap.setPixel(x, y, badgeColor)
      }
    }

    val result = FrameOcrParser().parseElements(
      elements = listOf(
        OcrTextElement("GBP/NZD (OTC)", null),
        OcrTextElement("1 minute", null),
        OcrTextElement("1.92000", Rect(900, 165, 980, 195)),
        OcrTextElement("1.91181", Rect(900, 290, 990, 320)),
        OcrTextElement("1.90000", Rect(900, 405, 980, 435)),
        OcrTextElement("11.911800", Rect(900, 490, 995, 520)),
      ),
      imageWidth = 1080,
      imageHeight = 720,
      sourceBitmap = bitmap,
    )

    assertEquals("M1", result.timeframeLabel)
    assertEquals(1.91181, result.currentPrice!!, 0.000001)
    assertFalse(result.usedFallback)
    bitmap.recycle()
  }

}
