
package com.example.vision

import android.graphics.Bitmap
import android.graphics.Color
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

data class OcrBoundingBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val height: Int get() = bottom - top
}

data class OcrTextElement(
    val text: String,
    val boundingBox: OcrBoundingBox?,
)

class FrameOcrParser {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val knownCurrencies = setOf(
        "USD", "EUR", "GBP", "JPY", "AUD", "CAD", "CHF", "NZD",
        "BRL", "MXN", "INR", "TRY", "AED", "SAR", "SGD", "HKD",
        "CNY", "KRW", "ZAR", "SEK", "NOK", "PLN", "THB", "IDR", "ARS"
    )

    private data class PriceCandidate(
        val price: Double,
        val box: OcrBoundingBox,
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
            sourceBitmap = bitmap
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
                                            boundingBox = line.boundingBox?.let { box ->
                                                OcrBoundingBox(box.left, box.top, box.right, box.bottom)
                                            }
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

    private fun extractCurrencyPairFromText(
        rawText: String
    ): Pair<String, Boolean>? {

        val upper = rawText.uppercase()
        val hasOtc = Regex("""\bOTC\b""").containsMatchIn(upper)

        val cleaned = upper
            .replace("|", "/")
            .replace("\\", "/")
            .replace(
                Regex("""(?<=[A-Z]{3})\s*[/\-_1lI|]+\s*(?=[A-Z]{3})"""),
                "/"
            )

        val directMatch = Regex(
            """\b([A-Z]{3})\s*/\s*([A-Z]{3})\b"""
        ).find(cleaned)

        if (directMatch != null) {
            val c1 = directMatch.groupValues[1]
            val c2 = directMatch.groupValues[2]

            if (c1 != c2 &&
                (c1 in knownCurrencies || c2 in knownCurrencies)
            ) {
                return ("$c1/$c2") to hasOtc
            }
        }

        val compactLetters = Regex("""[A-Z]{6,}""").findAll(
            upper.replace(Regex("""\bOTC\b"""), " ")
        )

        for (match in compactLetters) {
            val token = match.value

            if (token.length >= 6) {
                val c1 = token.substring(0, 3)
                val c2 = token.substring(3, 6)

                if (c1 != c2 &&
                    c1 in knownCurrencies &&
                    c2 in knownCurrencies
                ) {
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
        sourceBitmap: Bitmap? = null,
    ): OcrFrameReading {

        val safeWidth = imageWidth.coerceAtLeast(1)
        val safeHeight = imageHeight.coerceAtLeast(1)

        val cleanTexts = elements
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        var detectedPair: String? = null
        var isOtc = false

        val sortedByTop = elements.sortedBy {
            it.boundingBox?.top ?: 0
        }

        val searchOrder =
            sortedByTop.filter {
                val box = it.boundingBox
                box == null || box.top <= safeHeight * 0.50f
            } +
            sortedByTop.filter {
                val box = it.boundingBox
                box != null && box.top > safeHeight * 0.50f
            }

        for (element in searchOrder) {
            val found = extractCurrencyPairFromText(element.text)

            if (found != null) {
                val (basePair, otcInLine) = found

                isOtc = otcInLine
                detectedPair = if (isOtc) {
                    "$basePair (OTC)"
                } else {
                    basePair
                }
                break
            }
        }

        if (detectedPair != null && !isOtc) {
            isOtc = elements.any { element ->
                val box = element.boundingBox
                val topOk = box == null ||
                    box.top <= safeHeight * 0.45f

                topOk &&
                    Regex(
                        """\bOTC\b""",
                        RegexOption.IGNORE_CASE
                    ).containsMatchIn(element.text)
            }

            if (isOtc && !detectedPair.contains("OTC")) {
                detectedPair = "$detectedPair (OTC)"
            }
        }

        val cleanLastPair = lastKnownPair?.takeIf {
            it.isNotBlank() &&
                !it.contains("Fallback", true) &&
                !it.contains("N/A", true) &&
                !it.contains("CHART PAIR", true)
        }

        if (detectedPair == null && cleanLastPair != null) {
            isOtc = Regex(
                """\bOTC\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(cleanLastPair)
        }

        // Accept common OCR variants only in the upper chart toolbar.
        // This prevents axis labels and expiry times being mistaken for timeframe.
        val timeframeRegex = Regex(
            """(?<![A-Z0-9])(?:M\s*[1I|l]|1\s*M(?:IN(?:UTE)?)?|S\s*5|5\s*S|15\s*S|30\s*S|M\s*5|5\s*M)(?![A-Z0-9])""",
            RegexOption.IGNORE_CASE
        )

        var timeframe = "UNKNOWN"
        var timeframeDetected = false

        for (element in elements) {
            val box = element.boundingBox
            if (box != null && box.top > safeHeight * 0.60f) continue

            val match = timeframeRegex.find(element.text) ?: continue
            val rawValue = match.value
                .uppercase()
                .replace(Regex("\\s+"), "")

            timeframe = when {
                rawValue.matches(Regex("1M(?:IN(?:UTE)?)?")) -> "M1"
                rawValue.matches(Regex("M[1I|L]")) -> "M1"
                rawValue == "M5" || rawValue == "5M" -> "M5"
                rawValue == "S5" || rawValue == "5S" -> "S5"
                rawValue == "15S" -> "15S"
                rawValue == "30S" -> "30S"
                else -> rawValue.replace("|", "1").replace("I", "1").replace("L", "1")
            }
            timeframeDetected = true
            break
        }

        val priceRegex = Regex(
            """(?<!\d)\d{1,6}[.,]\d{2,6}(?!\d)"""
        )

        val candidatePrices = mutableListOf<PriceCandidate>()
        val rawScalePoints = mutableListOf<PriceScalePoint>()

        for (element in elements) {
            val box = element.boundingBox ?: continue
            val compactText = element.text.replace(" ", "")

            for (match in priceRegex.findAll(compactText)) {
                val value = match.value
                    .replace(",", ".")
                    .toDoubleOrNull()
                    ?: continue

                if (!value.isFinite() || value <= 0.0) {
                    continue
                }

                val isRightPriceAxis =
                    ((box.left + box.right) / 2) >= safeWidth * 0.75f

                val isChartArea =
                    ((box.top + box.bottom) / 2) >= safeHeight * 0.08f &&
                    ((box.top + box.bottom) / 2) <= safeHeight * 0.85f

                if (isRightPriceAxis && isChartArea) {
                    candidatePrices.add(
                        PriceCandidate(value, box)
                    )

                    rawScalePoints.add(
                        PriceScalePoint(
                            yPixel = ((box.top + box.bottom) / 2).toFloat(),
                            price = value
                        )
                    )
                }
            }
        }

        val uniqueCandidates = candidatePrices.distinctBy {
            Triple(
                it.price,
                it.box.left,
                it.box.top
            )
        }

        val sortedTicks = rawScalePoints
            .filter {
                it.price.isFinite() &&
                    it.price > 0.0 &&
                    it.yPixel.isFinite()
            }
            .sortedBy { it.yPixel }
            .distinctBy { it.price }

        val validScaleTicks = filterMonotonicScale(sortedTicks)

        // A current-price badge must agree with the visible price scale.
        // This rejects common OCR slips such as 1.911800 being read as 11.911800
        // when the surrounding axis is around 1.91.
        val scalePrices = validScaleTicks.map { it.price }.sorted()
        val scaleMedian = scalePrices.getOrNull(scalePrices.size / 2)
        val scaleStep = scalePrices.zipWithNext { a, b -> abs(b - a) }
            .filter { it.isFinite() && it > 0.0 }
            .sorted()
            .getOrNull(((scalePrices.size - 1) / 2).coerceAtLeast(0))
            ?: 0.0
        val scaleMargin = if (scaleMedian != null && scalePrices.size >= 2) {
            maxOf(scaleStep * 2.0, scaleMedian * 0.01)
        } else {
            Double.POSITIVE_INFINITY
        }
        val priceCandidatesConsistentWithScale = uniqueCandidates.filter { candidate ->
            scaleMedian == null || scalePrices.size < 2 ||
                candidate.price in
                    ((scalePrices.first() - scaleMargin)..(scalePrices.last() + scaleMargin))
        }

        val badgeCandidates = if (
            sourceBitmap != null &&
            !sourceBitmap.isRecycled
        ) {
            priceCandidatesConsistentWithScale.mapNotNull { candidate ->
                val score = activeBadgeScore(
                    bitmap = sourceBitmap,
                    textBox = candidate.box
                )

                if (score >= 0.08) {
                    candidate to score
                } else {
                    null
                }
            }
        } else {
            emptyList()
        }

        val activePriceCandidate: PriceCandidate? = when {
            badgeCandidates.isNotEmpty() -> {
                badgeCandidates
                    .maxByOrNull { it.second }
                    ?.first
            }

            priceCandidatesConsistentWithScale.size == 1 -> {
                priceCandidatesConsistentWithScale.first()
            }

            else -> {
                null
            }
        }

        val currentPriceFromScreen = activePriceCandidate
            ?.price
            ?.takeIf {
                it.isFinite() && it > 0.0
            }

        val countdownRegex = Regex(
            """^(?:[0-5]?\d:[0-5]\d|[0-5]?\d\s*[sS])$"""
        )

        val countdownCandidates = elements.mapNotNull { element ->
            val timerBox = element.boundingBox ?: return@mapNotNull null
            val timerText = element.text.trim().replace(Regex("\\s+"), "")
            if (countdownRegex.matches(timerText)) {
                Triple(timerText, timerBox, element)
            } else {
                null
            }
        }

        val countdown: String? = activePriceCandidate?.let { candidate ->
            val priceBox = candidate.box
            countdownCandidates
                .mapNotNull { (timerText, timerBox, _) ->
                    val verticalDistance = abs(
                        ((priceBox.top + priceBox.bottom) / 2f) -
                            ((timerBox.top + timerBox.bottom) / 2f)
                    )
                    val horizontalDistance = abs(
                        ((priceBox.left + priceBox.right) / 2f) -
                            ((timerBox.left + timerBox.right) / 2f)
                    )
                    val maxVerticalDistance = maxOf(
                        24f,
                        maxOf(
                            (priceBox.bottom - priceBox.top).toFloat(),
                            (timerBox.bottom - timerBox.top).toFloat()
                        ) * 1.5f
                    )
                    val maxHorizontalDistance = maxOf(180f, safeWidth * 0.20f)

                    if (
                        verticalDistance <= maxVerticalDistance &&
                        horizontalDistance <= maxHorizontalDistance
                    ) {
                        Triple(
                            timerText,
                            verticalDistance.toDouble(),
                            timerBox
                        )
                    } else {
                        null
                    }
                }
                .minByOrNull { it.second }
                ?.first
        }

        var clarity = 0.0

        if (detectedPair != null) {
            clarity += 0.25
        }

        if (currentPriceFromScreen != null) {
            clarity += 0.35
        }

        if (validScaleTicks.size >= 2) {
            clarity += 0.25
        } else if (
            validScaleTicks.size == 1 ||
            currentPriceFromScreen != null
        ) {
            clarity += 0.10
        }

        if (timeframeDetected) {
            clarity += 0.10
        }

        if (countdown != null) {
            clarity += 0.05
        }

        clarity = clarity.coerceIn(0.0, 1.0)

        val usedFallback =
            detectedPair == null &&
                currentPriceFromScreen == null

        val effectivePair = detectedPair
            ?: cleanLastPair
            ?: if (currentPriceFromScreen != null) {
                "QUOTEX CHART"
            } else {
                "WAITING CHART"
            }

        return OcrFrameReading(
            pairName = effectivePair,
            isOtc = isOtc,
            currentPrice = currentPriceFromScreen,
            timeframeLabel = timeframe,
            candleCountdown = countdown,
            scalePoints = validScaleTicks,
            ocrClarityScore = clarity,
            usedFallback = usedFallback,
            rawLabelsDetected = cleanTexts.take(16)
        )
    }

    private fun activeBadgeScore(
        bitmap: Bitmap,
        textBox: OcrBoundingBox,
    ): Double {

        if (bitmap.isRecycled ||
            bitmap.width <= 0 ||
            bitmap.height <= 0
        ) {
            return 0.0
        }

        val paddingX = (textBox.height * 0.75f)
            .toInt()
            .coerceAtLeast(5)

        val paddingY = (textBox.height * 0.55f)
            .toInt()
            .coerceAtLeast(4)

        val left = (textBox.left - paddingX).coerceAtLeast(0)
        val right = (textBox.right + paddingX)
            .coerceAtMost(bitmap.width)

        val top = (textBox.top - paddingY).coerceAtLeast(0)
        val bottom = (textBox.bottom + paddingY)
            .coerceAtMost(bitmap.height)

        if (right <= left || bottom <= top) {
            return 0.0
        }

        var badgePixels = 0
        var sampledPixels = 0

        val innerLeft = textBox.left.coerceIn(left, right)
        val innerRight = textBox.right.coerceIn(left, right)
        val innerTop = textBox.top.coerceIn(top, bottom)
        val innerBottom = textBox.bottom.coerceIn(top, bottom)

        for (y in top until bottom) {
            for (x in left until right) {

                // Include pixels behind OCR glyphs as well as the padding ring.
                // Quotex often places the live price on a tightly fitted colored badge.
                val pixel = bitmap.getPixel(x, y)

                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)

                sampledPixels++

                val isBlue =
                    blue >= 100 &&
                    blue > red * 1.25 &&
                    blue > green * 1.05

                val isGreen =
                    green >= 90 &&
                    green > red * 1.15 &&
                    green > blue * 1.05

                val isRed =
                    red >= 110 &&
                    red > green * 1.20 &&
                    red > blue * 1.15

                val isYellowOrOrange =
                    red >= 110 &&
                    green >= 75 &&
                    red > blue * 1.25 &&
                    abs(red - green) <= 100

                if (isBlue || isGreen || isRed || isYellowOrOrange) {
                    badgePixels++
                }
            }
        }

        if (sampledPixels == 0) {
            return 0.0
        }

        return badgePixels.toDouble() / sampledPixels.toDouble()
    }

    private fun filterMonotonicScale(
        ticks: List<PriceScalePoint>,
    ): List<PriceScalePoint> {

        if (ticks.size <= 1) return ticks

        val prices = ticks
            .map { it.price }
            .filter {
                it.isFinite() && it > 0.0
            }
            .sorted()

        if (prices.isEmpty()) {
            return emptyList()
        }

        val median = prices[prices.size / 2]

        val bandFiltered = ticks.filter {
            it.price.isFinite() &&
                it.price > 0.0 &&
                abs(it.price - median) <= median * 0.15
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
                    point.yPixel > previous.yPixel + 2f &&
                    point.price < previous.price
                ) {
                    monotonic.add(point)
                }
            }
        }

        return monotonic
    }
}
