
package com.example.vision

import android.graphics.Bitmap
import android.graphics.Rect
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
        "CNY", "KRW", "ZAR", "SEK", "NOK", "PLN", "THB", "IDR", "ARS"
    )

    private data class PriceCandidate(
        val price: Double,
        val box: Rect,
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

        // PAIR DETECTION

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

        // TIMEFRAME DETECTION ONLY
        // Do not extract countdowns from arbitrary screen text.

        val timeframeRegex = Regex(
            """\b(M\s*1|1\s*(?:M|MIN(?:UTE)?)|S5|5\s*S|15\s*S|30\s*S|M\s*5|5\s*M)\b""",
            RegexOption.IGNORE_CASE
        )

        var timeframe = "M1"
        var timeframeDetected = false

        for (element in elements) {
            if (!timeframeDetected) {
                val match = timeframeRegex.find(element.text)

                if (match != null) {
                    val value = match.value
                        .uppercase()
                        .replace(" ", "")

                    timeframe = when (value) {
                        "1M", "1MIN", "1MINUTE", "M1" -> "M1"
                        "5M", "M5" -> "M5"
                        "5S" -> "S5"
                        "15S" -> "15S"
                        "30S" -> "30S"
                        else -> value
                    }

                    timeframeDetected = true
                }
            }
        }

        // PRICE DETECTION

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
                    box.centerX() >= safeWidth * 0.75f

                val isChartArea =
                    box.centerY() >= safeHeight * 0.08f &&
                    box.centerY() <= safeHeight * 0.85f

                if (isRightPriceAxis && isChartArea) {
                    candidatePrices.add(
                        PriceCandidate(value, Rect(box))
                    )

                    rawScalePoints.add(
                        PriceScalePoint(
                            yPixel = box.centerY().toFloat(),
                            price = value
                        )
                    )
                }
            }
        }

        val uniqueCandidates = candidatePrices.distinctBy {
            Triple(
                it.price,
                it.box.centerX(),
                it.box.centerY()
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

        // ACTIVE BLUE PRICE BADGE DETECTION

        // Quotex can render the active-price badge in green, red, blue or yellow.
        // Prefer a visually confirmed badge, but reject it when it conflicts
        // strongly with the independently read price scale.
        val badgeCandidates = if (
            sourceBitmap != null &&
            !sourceBitmap.isRecycled
        ) {
            uniqueCandidates.mapNotNull { candidate ->
                val score = activeBadgeScore(
                    bitmap = sourceBitmap,
                    textBox = candidate.box
                )

                if (score >= 0.12) candidate to score else null
            }
        } else {
            emptyList()
        }

        val scaleMin = validScaleTicks.minOfOrNull { it.price }
        val scaleMax = validScaleTicks.maxOfOrNull { it.price }
        val scaleTolerance = if (
            scaleMin != null && scaleMax != null
        ) {
            (scaleMax - scaleMin).coerceAtLeast(scaleMin * 0.0001) * 0.20
        } else {
            0.0
        }

        fun agreesWithScale(candidate: PriceCandidate): Boolean {
            if (scaleMin == null || scaleMax == null) return true
            return candidate.price >= scaleMin - scaleTolerance &&
                candidate.price <= scaleMax + scaleTolerance
        }

        val visuallyConfirmedBadge = badgeCandidates
            .maxByOrNull { it.second }
            ?.first
            ?.takeIf(::agreesWithScale)

        val scaleConsistentCandidates = uniqueCandidates
            .filter(::agreesWithScale)

        val activePriceCandidate: PriceCandidate? = when {
            visuallyConfirmedBadge != null -> visuallyConfirmedBadge
            scaleConsistentCandidates.size == 1 ->
                scaleConsistentCandidates.single()
            validScaleTicks.size < 2 && uniqueCandidates.size == 1 ->
                uniqueCandidates.single()
            else -> null
        }

        val currentPriceFromScreen = activePriceCandidate
            ?.price
            ?.takeIf {
                it.isFinite() && it > 0.0
            }

        // ACTIVE CANDLE COUNTDOWN
        // Only accept a timer physically next to the active price badge.
        // All other clock/time labels on screen are ignored.

        val countdownRegex = Regex(
            """^(?:[0-5]?\d:[0-5]\d|[0-5]?\d\s*[sS])$"""
        )

        val countdown: String? = activePriceCandidate?.let { candidate ->

            val matchingTimers = elements.mapNotNull { element ->

                val timerBox = element.boundingBox
                    ?: return@mapNotNull null

                val timerText = element.text.trim()

                if (!countdownRegex.matches(timerText)) {
                    return@mapNotNull null
                }

                val priceBox = candidate.box

                val verticalTolerance = maxOf(
                    12,
                    maxOf(
                        priceBox.height(),
                        timerBox.height()
                    )
                )

                val verticalDistance = abs(
                    priceBox.centerY() - timerBox.centerY()
                )

                val horizontalGap = when {
                    timerBox.left >= priceBox.right ->
                        timerBox.left - priceBox.right

                    priceBox.left >= timerBox.right ->
                        priceBox.left - timerBox.right

                    else -> 0
                }

                val maxHorizontalGap = maxOf(
                    120,
                    priceBox.height() * 4
                )

                if (
                    verticalDistance <= verticalTolerance &&
                    horizontalGap <= maxHorizontalGap
                ) {
                    timerText
                } else {
                    null
                }
            }

            // If more than one possible timer is found, do not guess.
            matchingTimers.singleOrNull()
        }

        // OCR CLARITY

        var clarity = 0.0

        if (detectedPair != null) {
            clarity += 0.35
        }

        if (currentPriceFromScreen != null) {
            clarity += 0.35
        }

        if (validScaleTicks.size >= 2) {
            clarity += 0.15
        } else if (
            validScaleTicks.size == 1 ||
            currentPriceFromScreen != null
        ) {
            clarity += 0.10
        }

        if (timeframeDetected || countdown != null) {
            clarity += 0.15
        }

        clarity = clarity.coerceIn(0.0, 1.0)

        val usedFallback =
            detectedPair == null &&
                currentPriceFromScreen == null

        val effectivePair = detectedPair
            ?: cleanLastPair
            ?: if (currentPriceFromScreen != null) {
                "QUOTEX M1"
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

    /**
     * Checks the pixels surrounding an OCR price label.
     * Quotex's active price badge is expected to have a blue background.
     */
    private fun activeBadgeScore(
        bitmap: Bitmap,
        textBox: Rect,
    ): Double {

        if (bitmap.isRecycled ||
            bitmap.width <= 0 ||
            bitmap.height <= 0
        ) {
            return 0.0
        }

        val paddingX = (textBox.height() * 0.75f)
            .toInt()
            .coerceAtLeast(5)

        val paddingY = (textBox.height() * 0.55f)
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

                val insideText =
                    x >= innerLeft &&
                    x < innerRight &&
                    y >= innerTop &&
                    y < innerBottom

                if (insideText) continue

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
                    green >= 85 &&
                    green > red * 1.20 &&
                    green > blue * 1.10

                val isRed =
                    red >= 100 &&
                    red > green * 1.25 &&
                    red > blue * 1.15

                val isYellow =
                    red >= 130 &&
                    green >= 110 &&
                    blue < minOf(red, green) * 0.72

                if (isBlue || isGreen || isRed || isYellow) {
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
