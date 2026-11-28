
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

        return withTimeoutOrNull(3000L) {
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
                                cont.resume(items.distinctBy {
                                    Triple(
                                        it.text,
                                        it.boundingBox?.top,
                                        it.boundingBox?.left
                                    )
                                })
                            }
                        }
                        .addOnFailureListener {
                            if (cont.isActive) {
                                cont.resume(emptyList())
                            }
                        }

                } catch (_: Exception) {
                    if (cont.isActive) {
                        cont.resume(emptyList())
                    }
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

        val cleanTexts = elements
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        // 1. Currency pair detection

        val pairRegex = Regex(
            """\b([A-Z]{3}\s*[/\-]?\s*[A-Z]{3})(?:\s*\(?\s*OTC\s*\)?)?\b""",
            RegexOption.IGNORE_CASE
        )

        val otcRegex = Regex(
            """\bOTC\b""",
            RegexOption.IGNORE_CASE
        )

        var detectedPair: String? = null
        var isOtc = false

        val pairCandidates = elements
            .filter {
                val box = it.boundingBox
                box == null || box.top < imageHeight * 0.35f
            }
            .sortedBy {
                it.boundingBox?.top ?: 0
            }

        for (element in pairCandidates) {

            val text = element.text
                .uppercase()
                .replace("0", "O")

            val match = pairRegex.find(text) ?: continue

            val rawPair = match.groupValues[1]
                .replace("/", "")
                .replace("-", "")
                .replace(" ", "")

            if (rawPair.length != 6) continue

            val base = rawPair.substring(0, 3) +
                "/" + rawPair.substring(3, 6)

            isOtc = otcRegex.containsMatchIn(text)

            detectedPair = if (isOtc) {
                "$base (OTC)"
            } else {
                base
            }

            break
        }

        if (detectedPair != null && !isOtc) {

            isOtc = elements.any { element ->

                val box = element.boundingBox

                val topArea =
                    box == null ||
                    box.top < imageHeight * 0.25f

                topArea && otcRegex.containsMatchIn(element.text)
            }

            if (isOtc && !detectedPair.contains("OTC")) {
                detectedPair = "$detectedPair (OTC)"
            }
        }

        // 2. Timeframe detection

        val timeframeRegex = Regex(
            """\b(M1|1\s*M(?:IN)?|S5|5\s*S|15\s*S|30\s*S|M5|5\s*M)\b""",
            RegexOption.IGNORE_CASE
        )

        val countdownRegex = Regex(
            """\b(?:[0-5]?\d:[0-5]\d|[0-5]?\d\s*[sS])\b"""
        )

        var timeframe = "M1"
        var timeframeDetected = false
        var countdown: String? = null

        for (element in elements) {

            val text = element.text.trim()

            if (!timeframeDetected) {

                val match = timeframeRegex.find(text)

                if (match != null) {

                    val value = match.value
                        .uppercase()
                        .replace(" ", "")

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

        val priceRegex = Regex(
            """(?<!\d)\d{1,6}[.,]\d{2,6}(?!\d)"""
        )

        val allPrices = mutableListOf<Pair<Double, Rect?>>()
        val rightAxisPrices = mutableListOf<Pair<Double, Rect?>>()
        val rawScalePoints = mutableListOf<PriceScalePoint>()

        for (element in elements) {

            val box = element.boundingBox

            val matches = priceRegex.findAll(
                element.text.replace(" ", "")
            )

            for (match in matches) {

                val value = match.value
                    .replace(",", ".")
                    .toDoubleOrNull()
                    ?: continue

                if (!value.isFinite() || value <= 0.0) {
                    continue
                }

                allPrices.add(value to box)

                if (box != null) {

                    val isRightAxis =
                        box.centerX() >= imageWidth * 0.65f

                    val isChartArea =
                        box.centerY() >= imageHeight * 0.10f &&
                        box.centerY() <= imageHeight * 0.88f

                    if (isRightAxis) {
                        rightAxisPrices.add(value to box)
                    }

                    if (isRightAxis && isChartArea) {

                        rawScalePoints.add(
                            PriceScalePoint(
                                yPixel = box.centerY().toFloat(),
                                price = value
                            )
                        )
                    }
                }
            }
        }

        // Remove duplicate scale readings

        val sortedTicks = rawScalePoints
            .sortedBy { it.yPixel }
            .distinctBy { it.price }

        val validScaleTicks = filterMonotonicScale(
            ticks = sortedTicks,
            lastKnownPrice = lastKnownPrice
        )

        // 4. Current price selection

        val referencePrice =
            validScaleTicks
                .takeIf { it.isNotEmpty() }
                ?.let { ticks ->
                    ticks.map { it.price }.sorted()[ticks.size / 2]
                }
                ?: lastKnownPrice

        val filteredRight = rightAxisPrices.filter { item ->

            val reference = referencePrice

            reference == null ||
                abs(item.first - reference) <= reference * 0.12
        }

        val currentPriceFromScreen: Double? =

            if (filteredRight.isNotEmpty()) {

                filteredRight
                    .minByOrNull { item ->
                        val box = item.second
                        abs(
                            (box?.centerY() ?: imageHeight / 2) -
                                imageHeight * 0.5
                        )
                    }
                    ?.first

            } else if (validScaleTicks.isNotEmpty()) {

                validScaleTicks
                    .minByOrNull {
                        abs(
                            it.price -
                                (referencePrice ?: it.price)
                        )
                    }
                    ?.price

            } else {

                null
            }

        val currentPrice =
            currentPriceFromScreen ?: lastKnownPrice

        // 5. OCR clarity calculation

        var clarity = 0.0

        if (detectedPair != null) {
            clarity += 0.35
        }

        if (currentPriceFromScreen != null) {
            clarity += 0.25
        }

        if (validScaleTicks.size >= 3) {
            clarity += 0.25
        } else if (validScaleTicks.size == 2) {
            clarity += 0.15
        }

        if (timeframeDetected || countdown != null) {
            clarity += 0.15
        }

        clarity = clarity.coerceIn(0.0, 1.0)

        // 6. Fallback status

        val usedFallback =
            detectedPair == null ||
            currentPriceFromScreen == null ||
            validScaleTicks.size < 2

        return OcrFrameReading(
            pairName = detectedPair
                ?: lastKnownPair
                ?: "PAIR N/A (Fallback)",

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
        lastKnownPrice: Double?,
    ): List<PriceScalePoint> {

        if (ticks.size <= 1) {
            return ticks
        }

        val prices = ticks
            .map { it.price }
            .filter { it.isFinite() && it > 0.0 }
            .sorted()

        if (prices.isEmpty()) {
            return emptyList()
        }

        val median = prices[prices.size / 2]

        val anchor =
            if (
                lastKnownPrice != null &&
                lastKnownPrice.isFinite() &&
                lastKnownPrice > 0.0
            ) {
                median
            } else {
                median
            }

        val bandFiltered = ticks.filter {
            it.price.isFinite() &&
                it.price > 0.0 &&
                abs(it.price - anchor) <= anchor * 0.12
        }

        if (bandFiltered.size <= 1) {
            return bandFiltered
        }

        val monotonic = mutableListOf<PriceScalePoint>()

        for (point in bandFiltered) {

            if (monotonic.isEmpty()) {

                monotonic.add(point)

            } else {

                val previous = monotonic.last()

                if (
                    point.yPixel > previous.yPixel + 3f &&
                    point.price < previous.price
                ) {
                    monotonic.add(point)
                }
            }
        }

        return monotonic
    }
}
