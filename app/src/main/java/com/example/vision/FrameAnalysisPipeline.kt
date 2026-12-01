
package com.example.vision

import android.graphics.Bitmap
import com.example.analysis.SignalEngine
import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAnalysisResult

class FrameAnalysisPipeline(
    private val ocrParser: FrameOcrParser = FrameOcrParser(),
    private val visionExtractor: CandlestickVisionExtractor =
        CandlestickVisionExtractor(),
    private val signalEngine: SignalEngine = SignalEngine(),
    private val candleHistoryStore: com.example.data.CandleHistoryStore? = null,
) {

    companion object {
        private const val MIN_LIVE_CANDLES = 12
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

        // STEP 1: Read the current screen.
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

        // STEP 2: Accept only a fresh, valid OCR price.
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

                // Never carry an old pair's price into a new pair.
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

        // Old price is only an extraction hint.
        // It is never returned as a fresh live price.
        val anchorPrice =
            freshOcrPrice ?: if (isLiveMode) {
                lastKnownPrice
            } else {
                null
            }

        // STEP 3: Extract real screen candles.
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

        // Reject invalid OHLC data before analysis.
        val extractedCandles = sanitizeCandles(
            visionResult.candles
        )

        val sampleMode = mode == AnalyzerMode.SAMPLE_SCENARIO

        val candlesToAnalyze: List<Candle>
        var insufficientData = false

        // STEP 4: Select reliable candle data.
        when {

            fallbackCandles != null &&
                (sampleMode || mode == AnalyzerMode.OCR_FALLBACK) -> {

                candlesToAnalyze = sanitizeCandles(fallbackCandles)

                if (candlesToAnalyze.isEmpty()) {
                    insufficientData = true
                }
            }

            isLiveMode -> {

                // The rightmost screen candle is still forming.
                // Analyze only fully completed candles.
                if (extractedCandles.size >= MIN_LIVE_CANDLES + 1) {
                    val completedCandles = extractedCandles.dropLast(1)
                    val pairForHistory = lastKnownPair
                    candlesToAnalyze = if (
                        candleHistoryStore != null &&
                        !pairForHistory.isNullOrBlank() &&
                        freshOcrPrice != null &&
                        !ocrReading.usedFallback &&
                        !visionResult.priceIsNormalizedFallback
                    ) {
                        candleHistoryStore.update(pairForHistory, completedCandles)
                    } else {
                        completedCandles
                    }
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

        // STEP 5: Require fresh price and enough live candles.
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

        // STEP 6: Keep the engine safe from empty-list crashes.
        // This neutral series is never treated as real screen data.
        val evaluationCandles =
            if (candlesToAnalyze.isEmpty()) {
                buildNeutralFallbackSeries(
                    anchorPrice ?: 1.0
                )
            } else {
                candlesToAnalyze
            }

        // STEP 7: Calculate signal.
        // Missing price or insufficient live candles forces WAIT.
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

        // STEP 8: Return only the freshly detected live price.
        val cleanedPrice = if (isLiveMode) {
            freshOcrPrice ?: 0.0
        } else {
            result.currentPrice
        }

        return result.copy(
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
