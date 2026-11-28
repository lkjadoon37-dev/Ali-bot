package com.example.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.example.model.OcrFrameReading
import com.example.model.PriceScalePoint
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

data class OcrTextElement(
    val text: String,
    val boundingBox: Rect?,
)

class FrameOcrParser {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val knownCurrencies = setOf(
        "USD", "EUR", "GBP", "JPY", "AUD", "CAD", "CHF", "NZD",
        "BRL", "MXN", "INR", "TRY", "AED", "SAR", "SGD", "HKD",
        "CNY", "KRW", "ZAR", "SEK", "NOK", "PLN", "THB", "IDR"
    )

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

    private suspend fun recognizeWithTimeout(
        bitmap: Bitmap
    ): List<OcrTextElement> {
        return withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine { cont ->
                try {
                    val image = InputImage.fromBitmap(bitmap, 0)
                    recognizer.process(image)
                        .addOnSuccessListener { visionText: Text ->
                            val items = mutableListOf<OcrTextElement>()
                            for (block in visionText.textBlocks) {
                                for (line in block.lines) {
                                    items.add(
                                        OcrTextElement(
                                            text = line.text,
                                            boundingBox = line.boundingBox
                                        )
                                    )
                                }
                            }
                            if (cont.isActive) {
                                cont.resume(
                                    items.distinctBy {
                                        Triple(
                                            it.text.trim(),
                                            it.boundingBox?.top,
                                            it.boundingBox?.left
                                        )
                                    }
                                )
                            }
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(emptyList())
                        }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(emptyList())
                }
            }
        } ?: emptyList()
    }

    private fun extractCurrencyPairFromText(rawText: String): Pair<String, Boolean>? {
        val upper = rawText.uppercase()
        val hasOtc = Regex("""\bOTC\b""").containsMatchIn(upper)

        // Clean common OCR separator mistakes between 3-letter currency codes
        val cleaned = upper
            .replace("|", "/")
            .replace("\\", "/")
            .replace(Regex("""(?<=[A-Z]{3})\s*[/\-_1lI|]+\s*(?=[A-Z]{3})"""), "/")

        val directMatch = Regex("""\b([A-Z]{3})\s*/\s*([A-Z]{3})\b""").find(cleaned)
        if (directMatch != null) {
            val c1 = directMatch.groupValues[1]
            val c2 = directMatch.groupValues[2]
            if (c1 != c2 && (c1 in knownCurrencies || c2 in knownCurrencies)) {
                return ("$c1/$c2") to hasOtc
            }
        }

        // Fallback for 6-letter joined pairs like EURUSD or EURJPY
        val compactLetters = Regex("""[A-Z]{6,}""").findAll(
            upper.replace(Regex("""\bOTC\b"""), " ")
        )
        for (m in compactLetters) {
            val token = m.value
            if (token.length >= 6) {
                val c1 = token.substring(0, 3)
                val c2 = token.substring(3, 6)
                if (c1 != c2 && c1 in knownCurrencies && c2 in knownCurrencies) {
                    return ("$c1/$c2") to hasOtc
                }
            }
        }

        return null
    }

    fun parseElements(
        elements: List<OcrTextElement>,
        imageWidth: Int,
        imageHeight: Int,
        lastKnownPair: String? = null,
        lastKnownPrice: Double? = null,
    ): OcrFrameReading {
        val safeWidth = imageWidth.coerceAtLeast(1)
        val safeHeight = imageHeight.coerceAtLeast(1)

        val cleanTexts = elements
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        var detectedPair: String? = null
        var isOtc = false

        val sortedByTop = elements.sortedBy { it.boundingBox?.top ?: 0 }
        val searchOrder = sortedByTop.filter {
            val box = it.boundingBox
            box == null || box.top <= safeHeight * 0.50f
        } + sortedByTop.filter {
            val box = it.boundingBox
            box != null && box.top > safeHeight * 0.50f
        }

        for (element in searchOrder) {
            val found = extractCurrencyPairFromText(element.text)
            if (found != null) {
                val (basePair, otcInLine) = found
                isOtc = otcInLine
                detectedPair = if (isOtc) "$basePair (OTC)" else basePair
                break
            }
        }

        if (detectedPair != null && !isOtc) {
            isOtc = elements.any { el ->
                val box = el.boundingBox
                val topOk = box == null || box.top <= safeHeight * 0.45f
                topOk && Regex("""\bOTC\b""", RegexOption.IGNORE_CASE).containsMatchIn(el.text)
            }
            if (isOtc && !detectedPair.contains("OTC")) {
                detectedPair = "$detectedPair (OTC)"
            }
        }

        val cleanLastPair = lastKnownPair
            ?.takeIf { it.isNotBlank() && !it.contains("Fallback", true) && !it.contains("N/A", true) }

        if (detectedPair == null && cleanLastPair != null) {
            isOtc = Regex("""\bOTC\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleanLastPair)
        }

        // 2. Timeframe & countdown detection
        val timeframeRegex = Regex(
            """\b(M1|1\s*M(?:IN)?|S5|5\s*S|15\s*S|30\s*S|M5|5\s*M)\b""",
            RegexOption.IGNORE_CASE
        )
        val countdownRegex = Regex("""\b(?:[0-5]?\d:[0-5]\d|[0-5]?\d\s*[sS])\b""")

        var timeframe = "M1"
        var timeframeDetected = false
        var countdown: String? = null

        for (element in elements) {
            val text = element.text.trim()
            if (!timeframeDetected) {
                val match = timeframeRegex.find(text)
                if (match != null) {
                    val value = match.value.uppercase().replace(" ", "")
                    timeframe = when (value) {
                        "1M", "1MIN" -> "M1"
                        "5M" -> "M5"
                        "5S" -> "S5"
                        "15S" -> "15S"
                        "30S" -> "30S"
                        else -> value
                    }
                    timeframeDetected = true
                }
            }
            if (countdown == null) {
                countdown = countdownRegex.find(text)?.value
            }
        }

        // 3. Price extraction
        val priceRegex = Regex("""(?<!\d)\d{1,6}[.,]\d{2,6}(?!\d)""")

        val candidatePrices = mutableListOf<Pair<Double, Rect?>>()
        val rawScalePoints = mutableListOf<PriceScalePoint>()

        for (element in elements) {
            val box = element.boundingBox
            val compactText = element.text.replace(" ", "")
            val matches = priceRegex.findAll(compactText)

            for (match in matches) {
                val value = match.value.replace(",", ".").toDoubleOrNull() ?: continue
                if (!value.isFinite() || value <= 0.0) continue

                if (box != null) {
                    val isRightOrChartSide = box.centerX() >= safeWidth * 0.45f
                    val isChartArea = box.centerY() >= safeHeight * 0.06f &&
                        box.centerY() <= safeHeight * 0.92f

                    if (isRightOrChartSide && isChartArea) {
                        candidatePrices.add(value to box)
                        rawScalePoints.add(
                            PriceScalePoint(
                                yPixel = box.centerY().toFloat(),
                                price = value
                            )
                        )
                    }
                } else {
                    candidatePrices.add(value to null)
                }
            }
        }

        val sortedTicks = rawScalePoints
            .filter { it.price.isFinite() && it.price > 0.0 && it.yPixel.isFinite() }
            .sortedBy { it.yPixel }
            .distinctBy { it.price }

        val validScaleTicks = filterMonotonicScale(sortedTicks)

        // 4. Current price selection
        val referencePrice = validScaleTicks
            .takeIf { it.isNotEmpty() }
            ?.let { ticks -> ticks.map { it.price }.sorted()[ticks.size / 2] }

        val filteredPrices = candidatePrices.filter { item ->
            val ref = referencePrice
            ref == null || abs(item.first - ref) <= ref * 0.25
        }

        val currentPriceFromScreen: Double? = filteredPrices
            .minByOrNull { item ->
                val box = item.second
                abs((box?.centerY() ?: safeHeight / 2) - safeHeight * 0.5f)
            }
            ?.first
            ?.takeIf { it.isFinite() && it > 0.0 }

        val safeLastKnownPrice = lastKnownPrice?.takeIf { it.isFinite() && it > 0.0 }
        val currentPrice = currentPriceFromScreen ?: safeLastKnownPrice

        // 5. Clarity calculation
        var clarity = 0.0
        if (detectedPair != null) clarity += 0.35
        if (currentPriceFromScreen != null) clarity += 0.30
        if (validScaleTicks.size >= 2) {
            clarity += 0.20
        } else if (validScaleTicks.size == 1 || currentPriceFromScreen != null) {
            clarity += 0.10
        }
        if (timeframeDetected || countdown != null) clarity += 0.15

        clarity = clarity.coerceIn(0.0, 1.0)

        val usedFallback = (detectedPair == null && currentPriceFromScreen == null)

        val effectivePair = detectedPair
            ?: cleanLastPair
            ?: if (currentPriceFromScreen != null) "CHART PAIR" else "PAIR N/A (Fallback)"

        return OcrFrameReading(
            pairName = effectivePair,
            isOtc = isOtc,
            currentPrice = currentPrice,
            timeframeLabel = timeframe,
            candleCountdown = countdown,
            scalePoints = validScaleTicks,
            ocrClarityScore = clarity,
            usedFallback = usedFallback,
            rawLabelsDetected = cleanTexts.take(16)
        )
    }

    private fun filterMonotonicScale(
        ticks: List<PriceScalePoint>,
    ): List<PriceScalePoint> {
        if (ticks.size <= 1) return ticks

        val prices = ticks
            .map { it.price }
            .filter { it.isFinite() && it > 0.0 }
            .sorted()

        if (prices.isEmpty()) return emptyList()

        val median = prices[prices.size / 2]
        val bandFiltered = ticks.filter {
            it.price.isFinite() &&
                it.price > 0.0 &&
                abs(it.price - median) <= median * 0.25
        }

        if (bandFiltered.size <= 1) return bandFiltered

        val monotonic = mutableListOf<PriceScalePoint>()
        for (point in bandFiltered) {
            if (monotonic.isEmpty()) {
                monotonic.add(point)
            } else {
                val previous = monotonic.last()
                if (point.yPixel > previous.yPixel + 2f && point.price < previous.price) {
                    monotonic.add(point)
                }
            }
        }
        return monotonic
    }
}
