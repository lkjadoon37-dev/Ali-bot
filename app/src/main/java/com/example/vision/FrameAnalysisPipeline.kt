
package com.example.vision

import android.graphics.Bitmap
import com.example.analysis.SignalEngine
import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.IndicatorSnapshot
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import com.example.model.SupportResistanceSummary
import com.example.model.TrendDirection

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

    suspend fun analyzeLiveBitmap(bitmap: Bitmap): SignalAnalysisResult {
        return analyzeBitmapInternal(
            bitmap = bitmap,
            mode = AnalyzerMode.LIVE_SCREEN_SCAN,
            fallbackCandles = null
        )
    }

    suspend fun analyzeCapturedBitmap(bitmap: Bitmap): SignalAnalysisResult {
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
                timeframeLabel = "UNKNOWN",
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
            freshOcrPrice ?: if (isLiveMode) lastKnownPrice else null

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

        val extractedCandles = sanitizeCandles(visionResult.candles)

        // When the live price badge text is unreadable but the right-side price
        // axis has at least two validated ticks, the last candle close remains
        // calibrated to the chart's real price scale. Use that measured close
        // instead of forcing every otherwise-valid frame into OCR fallback.
        val visionCalibratedPrice = extractedCandles.lastOrNull()?.close?.takeIf {
            isLiveMode &&
                ocrReading.scalePoints.size >= 2 &&
                !visionResult.priceIsNormalizedFallback &&
                it.isFinite() &&
                it > 0.0
        }
        val analysisPrice = freshOcrPrice ?: visionCalibratedPrice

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
                if (extractedCandles.size >= MIN_LIVE_CANDLES + 1) {
                    // Last candle may still be forming. Exclude it.
                    candlesToAnalyze = extractedCandles.dropLast(1)
                } else {
                    // Keep real candles. Never replace them with fake history.
                    candlesToAnalyze = extractedCandles
                    insufficientData = true
                }
            }

            else -> {
                candlesToAnalyze = extractedCandles

                if (candlesToAnalyze.isEmpty()) {
                    insufficientData = true
                }
            }
        }

        val freshPriceMissing = isLiveMode && analysisPrice == null

        val mustUseFallback =
            insufficientData ||
                freshPriceMissing ||
                candlesToAnalyze.isEmpty()

        val effectiveOcr = if (mustUseFallback) {
            ocrReading.copy(
                currentPrice = if (isLiveMode) {
                    analysisPrice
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
            ocrReading.copy(currentPrice = analysisPrice)
        }

        val effectiveMode = if (
            !sampleMode &&
            (mustUseFallback || effectiveOcr.usedFallback)
        ) {
            AnalyzerMode.OCR_FALLBACK
        } else {
            mode
        }

        val hasNoRealCandles = candlesToAnalyze.isEmpty()

        // Internal placeholder is used only because the signal engine
        // requires at least one candle. It is removed from output.
        val evaluationCandles =
            if (hasNoRealCandles) {
                buildInternalEvaluationCandle(anchorPrice ?: 1.0)
            } else {
                candlesToAnalyze
            }

        val evaluatedResult = signalEngine.evaluateFrame(
            candles = evaluationCandles,
            ocrReading = effectiveOcr,
            mode = effectiveMode,
            priceIsNormalizedFallback =
                visionResult.priceIsNormalizedFallback ||
                    mustUseFallback ||
                    fallbackCandles != null ||
                    freshPriceMissing
        )

        val result = if (hasNoRealCandles) {
            clearUnavailableAnalysis(evaluatedResult)
        } else {
            evaluatedResult
        }

        val cleanedPrice = if (isLiveMode) {
            analysisPrice ?: 0.0
        } else {
            result.currentPrice
        }

        val detectedTimeframe = effectiveOcr.timeframeLabel.trim()
        val hasDetectedTimeframe =
            detectedTimeframe.isNotBlank() &&
                !detectedTimeframe.equals("UNKNOWN", ignoreCase = true)

        // A positively detected non-M1 timeframe invalidates all M1 engines.
        // An unreadable timeframe is different: keep scale-independent SMC and
        // Reversal analysis alive, but hold the Indicator Engine until M1 is
        // positively verified. This avoids false M1 trades without hiding
        // independent structure information.
        val isWrongLiveTimeframe =
            isLiveMode &&
                hasDetectedTimeframe &&
                !detectedTimeframe.equals("M1", ignoreCase = true)

        val isUnverifiedLiveTimeframe =
            isLiveMode && !hasDetectedTimeframe

        val finalResult = when {
            isWrongLiveTimeframe -> {
                val reason =
                    "WAIT: M1 chart required. Detected timeframe: " +
                        effectiveOcr.timeframeLabel
                result.copy(
                    signal = SignalAction.WAIT,
                    confidencePercent = 0,
                    decisionSummary = reason,
                    smcSignal = SignalAction.WAIT,
                    smcConfidencePercent = 0,
                    smcDecisionSummary = "SMC $reason",
                    reversalSignal = SignalAction.WAIT,
                    reversalConfidencePercent = 0,
                    reversalPhase = "M1 REQUIRED",
                    reversalEarlyWarning = false,
                    reversalConfirmed = false,
                    reversalSummary = "Reversal $reason"
                )
            }

            isUnverifiedLiveTimeframe -> {
                result.copy(
                    signal = SignalAction.WAIT,
                    confidencePercent = 0,
                    decisionSummary =
                        "WAIT: Timeframe unreadable. Confirm M1 on the Quotex chart. " +
                            "SMC and Reversal remain independently analyzed.",
                )
            }

            isLiveMode && insufficientData -> {
                val reason =
                    "WAIT: Need ${MIN_LIVE_CANDLES + 1} detected candles " +
                        "(${MIN_LIVE_CANDLES} closed + 1 forming); " +
                        "found ${extractedCandles.size}."
                // The 25-closed-candle threshold belongs to the
                // Indicator Engine only. SMC and Reversal keep their own
                // independent 12-valid-candle checks in SignalEngine.
                result.copy(
                    signal = SignalAction.WAIT,
                    confidencePercent = 0,
                    decisionSummary = reason
                )
            }

            isLiveMode && freshPriceMissing -> {
                val reason =
                    "WAIT: Current price unreadable and no calibrated price scale available."
                // A missing OCR price blocks the indicator decision,
                // but structure/reversal analysis can still use valid OHLC.
                result.copy(
                    signal = SignalAction.WAIT,
                    confidencePercent = 0,
                    decisionSummary = reason
                )
            }

            else -> result
        }

        return finalResult.copy(
            currentPrice = cleanedPrice,
            previewBitmap = bitmap
        )
    }

    private fun clearUnavailableAnalysis(
        result: SignalAnalysisResult
    ): SignalAnalysisResult {

        return result.copy(
            trend = TrendDirection.SIDEWAYS,
            signal = SignalAction.WAIT,
            confidencePercent = 0,
            decisionSummary =
                "WAIT: No reliable candles detected. " +
                    "Check chart visibility and price scale.",

            pattern = CandlestickPattern.NEUTRAL,

            indicators = IndicatorSnapshot(
                ema9Series = emptyList(),
                ema21Series = emptyList(),
                currentEma9 = 0.0,
                previousEma9 = 0.0,
                currentEma21 = 0.0,
                previousEma21 = 0.0,
                atr = 0.0
            ),

            srSummary = SupportResistanceSummary(
                immediateSupport = null,
                strongSupport = null,
                immediateResistance = null,
                strongResistance = null,
                allZones = emptyList()
            ),

            candles = emptyList(),

            criteria = result.criteria.map {
                it.copy(
                    detail = "Unavailable: no reliable candle data",
                    scoreEarned = 0,
                    passed = false,
                    bullishAligned = false,
                    bearishAligned = false
                )
            },

            wickRejection = result.wickRejection.copy(
                hasBullishLowerWick = false,
                hasBearishUpperWick = false,
                lowerWickRatio = 0.0,
                upperWickRatio = 0.0,
                nearSupportZone = null,
                nearResistanceZone = null,
                statusSummary = "No reliable candle data"
            ),

            smcSignal = SignalAction.WAIT,
            smcConfidencePercent = 0,
            smcDecisionSummary = "SMC WAIT: No reliable candles",
            smcStructure = "Not available",
            smcStructureBreakPrice = null,
            smcSwingHighPrice = null,
            smcSwingLowPrice = null,
            smcLiquiditySweep = "None",
            smcFvgDirection = "None",
            smcFvgLowerPrice = null,
            smcFvgUpperPrice = null,
            smcFvgActive = false,
            smcFvgStatus = "None",
            smcFvgMitigationPercent = 0.0,
            smcOrderBlockDirection = "None",
            smcOrderBlockLowerPrice = null,
            smcOrderBlockUpperPrice = null,
            smcOrderBlockRetested = false,
            smcOrderBlockStatus = "None",
            smcOrderBlockFresh = false,
            smcOrderBlockMitigated = false,
            smcBullishPoints = 0,
            smcBearishPoints = 0,
            smcSummary = "Unavailable: no reliable candles",

            reversalSignal = SignalAction.WAIT,
            reversalConfidencePercent = 0,
            reversalPhase = "NO REVERSAL",
            reversalEarlyWarning = false,
            reversalConfirmed = false,
            reversalSummary = "Unavailable: no reliable candles"
        )
    }

    private fun sanitizeCandles(candles: List<Candle>): List<Candle> {
        return candles.mapNotNull { candle ->
            val values = listOf(
                candle.open,
                candle.high,
                candle.low,
                candle.close
            )

            if (values.any { !it.isFinite() || it <= 0.0 }) {
                return@mapNotNull null
            }

            val actualHigh = maxOf(candle.open, candle.close)
            val actualLow = minOf(candle.open, candle.close)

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

    private fun buildInternalEvaluationCandle(
        anchor: Double
    ): List<Candle> {
        val safeAnchor = anchor.takeIf {
            it.isFinite() && it > 0.0
        } ?: 1.0

        val step = (safeAnchor * 0.0002).coerceAtLeast(0.000001)

        return listOf(
            Candle(
                index = 0,
                open = safeAnchor,
                high = safeAnchor + step,
                low = (safeAnchor - step).coerceAtLeast(0.000001),
                close = safeAnchor
            )
        )
    }
}
