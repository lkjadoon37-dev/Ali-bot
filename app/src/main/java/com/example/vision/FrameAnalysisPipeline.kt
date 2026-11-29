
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

        val isLiveMode =
            mode == AnalyzerMode.LIVE_SCREEN_SCAN ||
                mode == AnalyzerMode.CAPTURED_FRAME

        // STEP 1: OCR
        val ocrReading = try {
            ocrParser.parseBitmap(
                bitmap = bitmap,
                lastKnownPair = if (isLiveMode) lastKnownPair else null,
                lastKnownPrice = if (isLiveMode) lastKnownPrice else null
            )
        } catch (_: Exception) {
            OcrFrameReading(
                pairName = if (isLiveMode) (lastKnownPair ?: "WAITING CHART") else "OCR UNAVAILABLE",
                isOtc = false,
                currentPrice = if (isLiveMode) lastKnownPrice else null,
                timeframeLabel = "M1",
                candleCountdown = null,
                scalePoints = emptyList(),
                ocrClarityScore = 0.0,
                usedFallback = true,
                rawLabelsDetected = emptyList()
            )
        }

        // Save only fresh, non-fallback OCR information
        if (isLiveMode && !ocrReading.usedFallback) {
            if (
                ocrReading.pairName.isNotBlank() &&
                !ocrReading.pairName.contains("WAITING", true) &&
                !ocrReading.pairName.contains("Fallback", true)
            ) {
                lastKnownPair = ocrReading.pairName
            }

            val freshPrice = ocrReading.currentPrice?.takeIf {
                it.isFinite() && it > 0.0
            }

            if (freshPrice != null) {
                lastKnownPrice = freshPrice
            }
        }

        // STEP 2: Candle extraction
        val anchorPrice =
            ocrReading.currentPrice?.takeIf {
                it.isFinite() && it > 0.0
            } ?: if (isLiveMode) lastKnownPrice else null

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

        val extractedCandles = visionResult.candles
        val sampleMode = mode == AnalyzerMode.SAMPLE_SCENARIO

        val candlesToAnalyze: List<Candle>
        var insufficientData = false

        // STEP 3: Select candle data without inventing 1.0850 on live frames
        when {
            fallbackCandles != null &&
                (sampleMode || mode == AnalyzerMode.OCR_FALLBACK) -> {
                candlesToAnalyze = fallbackCandles
            }

            extractedCandles.size >= 8 -> {
                candlesToAnalyze = extractedCandles

                if (isLiveMode) {
                    updateRollingBuffer(extractedCandles)
                }
            }

            isLiveMode && extractedCandles.isNotEmpty() -> {
                insufficientData = true
                candlesToAnalyze = extractedCandles
            }

            isLiveMode -> {
                insufficientData = true
                candlesToAnalyze = emptyList()
            }

            else -> {
                insufficientData = true
                candlesToAnalyze =
                    if (extractedCandles.isNotEmpty()) {
                        extractedCandles
                    } else {
                        buildNeutralFallbackSeries(anchorPrice ?: 1.0850)
                    }
            }
        }

        val resolvedPrice =
            anchorPrice ?: if (isLiveMode) 0.0 else 1.0850

        val effectiveOcr = if (
            insufficientData ||
            candlesToAnalyze.isEmpty()
        ) {
            ocrReading.copy(
                currentPrice =
                    if (resolvedPrice > 0.0) resolvedPrice else null,
                ocrClarityScore =
                    minOf(ocrReading.ocrClarityScore, 0.15),
                usedFallback = isLiveMode
            )
        } else {
            ocrReading.copy(
                currentPrice =
                    if (resolvedPrice > 0.0) {
                        resolvedPrice
                    } else {
                        ocrReading.currentPrice
                    }
            )
        }

        val effectiveMode = if (
            !sampleMode &&
            (
                insufficientData ||
                    effectiveOcr.usedFallback ||
                    candlesToAnalyze.isEmpty()
                )
        ) {
            AnalyzerMode.OCR_FALLBACK
        } else {
            mode
        }

        // Empty candle lists are not accepted by SignalConfirmationEngine.
        // Use a neutral fallback so the frame returns WAIT instead of crashing.
        val evaluationCandles =
            if (candlesToAnalyze.isEmpty()) {
                buildNeutralFallbackSeries(anchorPrice ?: 1.0850)
            } else {
                candlesToAnalyze
            }

        val result = signalEngine.evaluateFrame(
            candles = evaluationCandles,
            ocrReading = effectiveOcr,
            mode = effectiveMode,
            priceIsNormalizedFallback =
                visionResult.priceIsNormalizedFallback ||
                    insufficientData ||
                    candlesToAnalyze.isEmpty() ||
                    fallbackCandles != null
        )

        val cleanedPrice = if (
            isLiveMode &&
            (
                candlesToAnalyze.isEmpty() ||
                    result.currentPrice == 1.085 ||
                    result.currentPrice == 1.08500
                ) &&
            (anchorPrice == null || anchorPrice == 1.085)
        ) {
            0.0
        } else {
            result.currentPrice
        }

        return result.copy(
            currentPrice = cleanedPrice,
            previewBitmap = bitmap
        )
    }

    private fun updateRollingBuffer(
        newCandles: List<Candle>
    ) {
        rollingLiveCandles.clear()
        rollingLiveCandles.addAll(
            newCandles.takeLast(32)
        )
    }

    private fun buildNeutralFallbackSeries(
        anchor: Double
    ): List<Candle> {
        val safeAnchor = anchor.takeIf {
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
