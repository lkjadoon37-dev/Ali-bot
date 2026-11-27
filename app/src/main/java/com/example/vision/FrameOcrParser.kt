package com.example.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.model.OcrFrameReading
import com.example.model.PriceScalePoint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs

data class OcrTextElement(
  val text: String,
  val boundingBox: Rect?,
)

class FrameOcrParser {

  private val recognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  suspend fun parseBitmap(
    bitmap: Bitmap,
    lastKnownPair: String? = null,
    lastKnownPrice: Double? = null,
  ): OcrFrameReading {
    val elements = recognizeWithTimeout(bitmap)
    return parseElements(
      elements = elements,
      imageWidth = bitmap.width,
      imageHeight = bitmap.height,
      lastKnownPair = lastKnownPair,
      lastKnownPrice = lastKnownPrice,
    )
  }

  private suspend fun recognizeWithTimeout(bitmap: Bitmap): List<OcrTextElement> {
    return withTimeoutOrNull(1800L) {
      suspendCancellableCoroutine { cont ->
        try {
          val image = InputImage.fromBitmap(bitmap, 0)
          recognizer
            .process(image)
            .addOnSuccessListener { visionText: Text ->
              val items = mutableListOf<OcrTextElement>()
              for (block in visionText.textBlocks) {
                items.add(OcrTextElement(block.text, block.boundingBox))
                for (line in block.lines) {
                  items.add(OcrTextElement(line.text, line.boundingBox))
                }
              }
              if (cont.isActive) cont.resume(items)
            }
            .addOnFailureListener {
              if (cont.isActive) cont.resume(emptyList())
            }
        } catch (_: Throwable) {
          if (cont.isActive) cont.resume(emptyList())
        }
      }
    } ?: emptyList()
  }

  fun parseElements(
    elements: List<OcrTextElement>,
    imageWidth: Int,
    imageHeight: Int,
    lastKnownPair: String? = null,
    lastKnownPrice: Double? = null,
  ): OcrFrameReading {
    val cleanTexts =
      elements
        .map { it.text.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    // 1. Detect active pair (live or OTC)
    var detectedPair: String? = null
    var isOtc = false

    val pairRegex = Regex("""([A-Z]{3,5}\s*[/\-]\s*[A-Z]{3,5})(?:\s*\(?\s*OTC\s*\)?)?""", RegexOption.IGNORE_CASE)
    val otcTokenRegex = Regex("""\bOTC\b""", RegexOption.IGNORE_CASE)

    for (element in elements) {
      val line = element.text.replace("\n", " ").trim()
      val match = pairRegex.find(line)
      if (match != null) {
        val base = match.groupValues[1].uppercase().replace(" ", "").replace("-", "/")
        val hasOtc = otcTokenRegex.containsMatchIn(line)
        detectedPair = if (hasOtc) "$base (OTC)" else base
        isOtc = hasOtc
        break
      }
    }

    // Secondary pass: check if OTC appears near top bar even if split from pair name
    if (detectedPair != null && !isOtc) {
      isOtc =
        elements.any { el ->
          val topArea = (el.boundingBox?.top ?: 0) < imageHeight * 0.25f
          topArea && otcTokenRegex.containsMatchIn(el.text)
        }
      if (isOtc && !detectedPair.contains("OTC")) {
        detectedPair = "$detectedPair (OTC)"
      }
    }

    // 2. Detect timeframe & candle countdown
    val tfRegex = Regex("""\b(M1|1\s*m|1\s*min|S5|15s|30s|5m|M5)\b""", RegexOption.IGNORE_CASE)
    val timerRegex = Regex("""\b0[0-5]:[0-5][0-9]\b""")

    var timeframe = "M1"
    var tfDetected = false
    var countdown: String? = null

    for (el in elements) {
      val text = el.text.trim()
      if (!tfDetected) {
        tfRegex.find(text)?.let {
          timeframe = it.groupValues[1].uppercase().replace(" ", "")
          if (timeframe == "1M" || timeframe == "1MIN") timeframe = "M1"
          tfDetected = true
        }
      }
      if (countdown == null) {
        timerRegex.find(text)?.let { countdown = it.value }
      }
    }

    // 3. Detect right-axis price scale & current price
    val priceRegex = Regex("""\b\d{1,6}\.\d{2,5}\b""")
    val rawScalePoints = mutableListOf<PriceScalePoint>()
    val allNumericPrices = mutableListOf<Pair<Double, Rect?>>()

    for (el in elements) {
      val box = el.boundingBox
      val matches = priceRegex.findAll(el.text.replace(",", "."))
      for (m in matches) {
        val value = m.value.toDoubleOrNull() ?: continue
        if (value <= 0.0) continue
        allNumericPrices.add(value to box)

        val isRightAxis =
          box == null || box.centerX() >= imageWidth * 0.68f
        val isChartVerticalBand =
          box == null || (box.centerY() in (imageHeight * 0.10f).toInt()..(imageHeight * 0.88f).toInt())

        if (isRightAxis && isChartVerticalBand) {
          val y = box?.centerY()?.toFloat() ?: (imageHeight * 0.5f)
          rawScalePoints.add(PriceScalePoint(yPixel = y, price = value))
        }
      }
    }

    // Deduplicate & filter monotonically decreasing price-vs-Y ticks (higher Y = lower price on screen)
    val sortedTicks = rawScalePoints.sortedBy { it.yPixel }.distinctBy { it.price }
    val validScaleTicks = filterMonotonicScale(sortedTicks)

    // Current price: look for a right-axis price or largest prominent price label, falling back to scale midpoint
    val currentPrice: Double? =
      when {
        validScaleTicks.size >= 2 -> {
          // Prefer a duplicate/highlighted price badge if present in allNumericPrices
          val grouped = allNumericPrices.groupingBy { it.first }.eachCount()
          val repeated = grouped.entries.firstOrNull { it.value >= 2 }?.key
          repeated ?: validScaleTicks[validScaleTicks.size / 2].price
        }
        allNumericPrices.isNotEmpty() -> allNumericPrices.first().first
        else -> lastKnownPrice
      }

    val usedFallback = detectedPair == null || validScaleTicks.size < 2 || currentPrice == null

    // Compute clarity score (0.0 .. 1.0)
    var clarity = 0.0
    if (detectedPair != null) clarity += 0.35
    if (currentPrice != null) clarity += 0.25
    if (validScaleTicks.size >= 3) clarity += 0.25
    else if (validScaleTicks.size == 2) clarity += 0.15
    if (tfDetected || countdown != null) clarity += 0.15
    clarity = clarity.coerceIn(0.0, 1.0)

    return OcrFrameReading(
      pairName = detectedPair ?: lastKnownPair ?: "PAIR N/A (Fallback)",
      isOtc = isOtc,
      currentPrice = currentPrice,
      timeframeLabel = timeframe,
      candleCountdown = countdown,
      scalePoints = validScaleTicks,
      ocrClarityScore = clarity,
      usedFallback = usedFallback,
      rawLabelsDetected = cleanTexts.take(16),
    )
  }

  private fun filterMonotonicScale(ticks: List<PriceScalePoint>): List<PriceScalePoint> {
    if (ticks.size <= 1) return ticks
    val median = ticks.map { it.price }.sorted()[ticks.size / 2]
    // Keep numbers within +-15% of median to reject stray unrelated numbers (like payout 87% or timer)
    val bandFiltered = ticks.filter { abs(it.price - median) <= median * 0.15 }
    if (bandFiltered.size <= 1) return bandFiltered

    val monotonic = mutableListOf<PriceScalePoint>()
    for (pt in bandFiltered) {
      if (monotonic.isEmpty()) {
        monotonic.add(pt)
      } else {
        val last = monotonic.last()
        if (pt.yPixel > last.yPixel + 8f && pt.price < last.price) {
          monotonic.add(pt)
        }
      }
    }
    return monotonic
  }
}
