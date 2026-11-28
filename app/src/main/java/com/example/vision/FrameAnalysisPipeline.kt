
package com.example.vision

import android.graphics.Bitmap
import com.example.analysis.SignalEngine
import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAnalysisResult
import kotlin.math.abs

class FrameAnalysisPipeline(
    private val ocrParser: FrameOcrParser = FrameOcrParser(),
    private val visionExtractor: CandlestickVisionExtractor =
        CandlestickVisionExtractor(),
    private val signalEngine: SignalEngine = SignalEngine(),
) {

    private var lastKnownPair: String? = null
    private var lastKnownPrice: Double? = null

    private val rollingLiveCandles = mutableListOf<Candle>()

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

        // STEP 1: OCR
        val ocrReading = try {

            ocrParser.parseBitmap(
                bitmap = bitmap,
                lastKnownPair = if (
                    mode == AnalyzerMode.LIVE_SCREEN_SCAN
                ) lastKnownPair else null,
                lastKnownPrice = if (
                    mode == AnalyzerMode.LIVE_SCREEN_SCAN
                ) lastKnownPrice else null
            )

        } catch (_: Exception) {

            OcrFrameReading(
                pairName = lastKnownPair ?: "OCR UNAVAILABLE",
                isOtc = false,
                currentPrice = lastKnownPrice,
                timeframeLabel = "M1",
                candleCountdown = null,
                scalePoints = emptyList(),
                ocrClarityScore = 0.0,
                usedFallback = true,
                rawLabelsDetected = emptyList()
            )
        }

        // Save only fresh OCR information
        if (
            mode == AnalyzerMode.LIVE_SCREEN_SCAN &&
            !ocrReading.usedFallback
        ) {
            lastKnownPair = ocrReading.pairName

            if (ocrReading.currentPrice != null) {
                lastKnownPrice = ocrReading.currentPrice
            }
        }

        // STEP 2: Candle extraction
        val visionResult = try {

            visionExtractor.extractCandles(
                bitmap = bitmap,
                scalePoints = ocrReading.scalePoints,
                fallbackAnchorPrice = ocrReading.currentPrice
            )

        } catch (_: Exception) {

            VisionExtractionResult(
                candles = emptyList(),
                priceIsNormalizedFallback = true
            )
        }

        // STEP 3: Select reliable candle data
        val extractedCandles = visionResult.candles

        val sampleMode =
            mode == AnalyzerMode.SAMPLE_SCENARIO

        val candlesToAnalyze: List<Candle>

        var insufficientData = false

        when {

            // Sample scenarios use their supplied reference candles
            fallbackCandles != null &&
                (sampleMode || mode == AnalyzerMode.OCR_FALLBACK) -> {

                candlesToAnalyze = fallbackCandles
            }

            // Real screen data
            extractedCandles.size >= 12 -> {

                candlesToAnalyze = extractedCandles

                if (mode == AnalyzerMode.LIVE_SCREEN_SCAN) {
                    updateRollingBuffer(extractedCandles)
                }
            }

            // Not enough candles: use previously captured real data
            mode == AnalyzerMode.LIVE_SCREEN_SCAN &&
                rollingLiveCandles.size >= 12 -> {

                candlesToAnalyze = rollingLiveCandles.toList()
                insufficientData = true
            }

            // Never manufacture candles to create a trading signal
            else -> {

                insufficientData = true

                candlesToAnalyze =
                    if (extractedCandles.isNotEmpty()) {
                        extractedCandles
                    } else {
                        buildNeutralFallbackSeries(
                            ocrReading.currentPrice ?: 1.0850
                        )
                    }
            }
        }

        // STEP 4: Validate OCR and extraction
        val effectiveOcr = if (
            insufficientData ||
            visionResult.candles.isEmpty()
        ) {

            ocrReading.copy(
                ocrClarityScore = minOf(
                    ocrReading.ocrClarityScore,
                    0.15
                ),
                usedFallback = true
            )

        } else {
            ocrReading
        }

        // STEP 5: Force fallback mode when data is unreliable
        val effectiveMode = if (
            insufficientData ||
            effectiveOcr.usedFallback
        ) {
            AnalyzerMode.OCR_FALLBACK
        } else {
            mode
        }

        // STEP 6: Signal calculation
        val result = signalEngine.evaluateFrame(
            candles = candlesToAnalyze,
            ocrReading = effectiveOcr,
            mode = effectiveMode,
            priceIsNormalizedFallback =
                visionResult.priceIsNormalizedFallback ||
                insufficientData ||
                fallbackCandles != null
        )

        return result.copy(
            previewBitmap = bitmap
        )
    }

    // Keep only actual extracted candles
    private fun updateRollingBuffer(
        newCandles: List<Candle>
    ) {

        rollingLiveCandles.clear()

        rollingLiveCandles.addAll(
            newCandles.takeLast(32)
        )
    }

    // Neutral fallback is explicitly marked as synthetic
    private fun buildNeutralFallbackSeries(
        anchor: Double
    ): List<Candle> {

        val safeAnchor =
            anchor.takeIf {
                it.isFinite() && it > 0.0
            } ?: 1.0850

        val step = safeAnchor * 0.0002

        return (0 until 22).map { index ->

            Candle(
                index = index,
                open = safeAnchor,
                high = safeAnchor + step,
                low = safeAnchor - step,
                close = safeAnchor,
                volume = 1.0
            )
        }
    }
}
