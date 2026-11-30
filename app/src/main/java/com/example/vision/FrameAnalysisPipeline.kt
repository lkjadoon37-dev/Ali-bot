
package com.example.vision

import android.graphics.Bitmap
import com.example.analysis.SignalEngine
import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult

class FrameAnalysisPipeline(
    private val ocrParser: FrameOcrParser = FrameOcrParser(),
    private val visionExtractor: CandlestickVisionExtractor =
        CandlestickVisionExtractor(),
    private val signalEngine: SignalEngine = SignalEngine(),
) {

    companion object {
        private const val MIN_LIVE_CANDLES = 25
    }

    private var lastKnownPair: String? = null
    private var lastKnownPrice: Double? = null

    suspend fun analyzeLiveBitmap(
        bitmap: Bitmap
    ): SignalAnalysisResult {
        return analyzeBitmapInternal(
            bitmap = bitmap,
            mode = AnalyzerMode.LIVE_SCREEN_SCAN,
            fallbackCandles = null
        )
    }

    suspend fun analyzeCapturedBitmap(
        bitmap: Bitmap
    ): SignalAnalysisResult {
        return analyzeBitmapInternal(
            bitmap = bitmap,
            mode = AnalyzerMode.CAPTURED_FRAME,
            fallbackCandles = null
        )
    }

    suspend fun analyzeSampleScenario(
        scenario: SampleScenarioType
    ): SignalAnalysisResult {

        val pkg = SampleChartGenerator.generateScenario(scenario)

        return analyzeBitmapInternal(
            bitmap = pkg.bitmap,
            mode = if (
                scenario == SampleScenarioType.OCR_MISSING_LABELS_FALLBACK
            ) {
                AnalyzerMode.OCR_FALLBACK
            } else {
                AnalyzerMode.SAMPLE_SCENARIO
            },
            fallbackCandles = pkg.expectedCandles
        )
    }

    private suspend fun analyzeBitmapInternal(
        bitmap: Bitmap,
        mode: AnalyzerMode,
        fallbackCandles: List<Candle>?,
    ): SignalAnalysisResult {

        val isLiveMode =
            mode == AnalyzerMode.LIVE_SCREEN_SCAN ||
                mode == AnalyzerMode.CAPTURED_FRAME

        val ocrReading = try {
            ocrParser.parseBitmap(
                bitmap = bitmap,
                lastKnownPair = if (isLiveMode) lastKnownPair else null,
                lastKnownPrice = if (isLiveMode) lastKnownPrice else null
            )
        } catch (_: Exception) {
            OcrFrameReading(
                pairName = if (isLiveMode) {
                    lastKnownPair ?: "WAITING CHART"
                } else {
                    "OCR UNAVAILABLE"
                },
                isOtc = false,
                currentPrice = null,
                timeframeLabel = "M1",
                candleCountdown = null,
                scalePoints = emptyList(),
                ocrClarityScore = 0.0,
                usedFallback = true,
                rawLabelsDetected = emptyList()
            )
        }

        val freshOcrPrice = ocrReading.currentPrice?.takeIf {
            it.isFinite() && it > 0.0
        }

        if (isLiveMode) {

            val detectedPair = ocrReading.pairName.trim()

            val isUsablePair =
                detectedPair.contains("/") &&
                    !detectedPair.contains("WAITING", true) &&
                    !detectedPair.contains("FALLBACK", true)

            if (isUsablePair) {

                val previousPair = lastKnownPair

                if (
                    previousPair != null &&
                    !previousPair.equals(detectedPair, ignoreCase = true)
                ) {
                    lastKnownPrice = null
                }

                lastKnownPair = detectedPair
            }

            if (freshOcrPrice != null && !ocrReading.usedFallback) {
                lastKnownPrice = freshOcrPrice
            }
        }

        val anchorPrice =
            freshOcrPrice ?: if (isLiveMode) {
                lastKnownPrice
            } else {
                null
            }

        val visionResult = try {
            visionExtractor.extractCandles(
                bitmap = bitmap,
                scalePoints = ocrReading.scalePoints,
                fallbackAnchorPrice = anchorPrice
            )
        } catch (_: Exception) {
            VisionExtractionResult(
                candles = emptyList(),
                priceIsNormalizedFallback = true
            )
        }

        val extractedCandles = sanitizeCandles(
            visionResult.candles
        )

        val sampleMode = mode == AnalyzerMode.SAMPLE_SCENARIO

        val candlesToAnalyze: List<Candle>
        var insufficientData = false

        when {

            fallbackCandles != null &&
                (sampleMode || mode == AnalyzerMode.OCR_FALLBACK) -> {

                candlesToAnalyze = sanitizeCandles(fallbackCandles)

                if (candlesToAnalyze.isEmpty()) {
                    insufficientData = true
                }
            }

            isLiveMode -> {

                // آخری بنتی ہوئی کینڈل کو خارج رکھیں۔
                // 26 کینڈلز ملنے پر 25 مکمل کینڈلز استعمال ہوں گی۔
                if (extractedCandles.size >= MIN_LIVE_CANDLES + 1) {
                    candlesToAnalyze = extractedCandles.dropLast(1)
                } else {
                    insufficientData = true
                    candlesToAnalyze = emptyList()
                }
            }

            else -> {

                candlesToAnalyze = extractedCandles

                if (candlesToAnalyze.isEmpty()) {
                    insufficientData = true
                }
            }
        }

        val freshPriceMissing =
            isLiveMode && freshOcrPrice == null

        val mustUseFallback =
            insufficientData ||
                freshPriceMissing ||
                candlesToAnalyze.isEmpty()

        val effectiveOcr = if (mustUseFallback) {

            ocrReading.copy(
                currentPrice = if (isLiveMode) {
                    freshOcrPrice
                } else {
                    ocrReading.currentPrice
                },
                ocrClarityScore = minOf(
                    ocrReading.ocrClarityScore,
                    if (freshPriceMissing) 0.10 else 0.15
                ),
                usedFallback = true
            )

        } else {

            ocrReading.copy(
                currentPrice = freshOcrPrice
            )
        }

        val effectiveMode = if (
            !sampleMode &&
            (
                mustUseFallback ||
                    effectiveOcr.usedFallback
            )
        ) {
            AnalyzerMode.OCR_FALLBACK
        } else {
            mode
        }

        val evaluationCandles =
            if (candlesToAnalyze.isEmpty()) {
                buildNeutralFallbackSeries(
                    anchorPrice ?: 1.0
                )
            } else {
                candlesToAnalyze
            }

        val result = signalEngine.evaluateFrame(
            candles = evaluationCandles,
            ocrReading = effectiveOcr,
            mode = effectiveMode,
            priceIsNormalizedFallback =
                visionResult.priceIsNormalizedFallback ||
                    mustUseFallback ||
                    fallbackCandles != null ||
                    freshPriceMissing
        )

        val cleanedPrice = if (isLiveMode) {
            freshOcrPrice ?: 0.0
        } else {
            result.currentPrice
        }

        // لائیو اور کیپچرڈ چارٹ میں صرف M1 کی اجازت ہے۔
        // M5، S5 یا دوسرے ٹائم فریم پر CALL/PUT نہیں دینا۔
        val isWrongLiveTimeframe =
            isLiveMode &&
                !effectiveOcr.timeframeLabel
                    .trim()
                    .equals("M1", ignoreCase = true)

        val finalResult = if (isWrongLiveTimeframe) {
            result.copy(
                signal = SignalAction.WAIT,
                confidencePercent = minOf(
                    result.confidencePercent,
                    60
                ),
                decisionSummary =
                    "WAIT: M1 chart required. Detected timeframe: " +
                        effectiveOcr.timeframeLabel
            )
        } else {
            result
        }

        return finalResult.copy(
            currentPrice = cleanedPrice,
            previewBitmap = bitmap
        )
    }

    private fun sanitizeCandles(
        candles: List<Candle>
    ): List<Candle> {

        return candles.mapNotNull { candle ->

            val values = listOf(
                candle.open,
                candle.high,
                candle.low,
                candle.close
            )

            if (values.any {
                    !it.isFinite() || it <= 0.0
                }
            ) {
                return@mapNotNull null
            }

            val actualHigh = maxOf(
                candle.open,
                candle.close
            )

            val actualLow = minOf(
                candle.open,
                candle.close
            )

            if (
                candle.high < actualHigh ||
                candle.low > actualLow ||
                candle.high <= candle.low
            ) {
                return@mapNotNull null
            }

            candle.copy(index = 0)
        }.mapIndexed { index, candle ->
            candle.copy(index = index)
        }
    }

    private fun buildNeutralFallbackSeries(
        anchor: Double
    ): List<Candle> {

        val safeAnchor = anchor.takeIf {
            it.isFinite() && it > 0.0
        } ?: 1.0

        val step = safeAnchor * 0.0002

        return (0 until 22).map { index ->
            Candle(
                index = index,
                open = safeAnchor,
                high = safeAnchor + step,
                low = (safeAnchor - step).coerceAtLeast(0.000001),
                close = safeAnchor
            )
        }
    }
}
