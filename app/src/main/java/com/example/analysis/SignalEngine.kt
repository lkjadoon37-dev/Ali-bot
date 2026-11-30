package com.example.analysis

import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.OcrFrameReading
import com.example.model.SignalAnalysisResult
import com.example.model.SignalAction
import com.example.model.SupportResistanceSummary

data class EmaPairSeries(
    val ema9: List<Double>,
    val ema21: List<Double>,
)

class SignalEngine {

    fun calculateEma(
        values: List<Double>,
        period: Int,
    ): List<Double> {
        return TechnicalIndicatorEngine.computeEmaSeries(values, period)
    }

    fun calculateEma9And21(closes: List<Double>): EmaPairSeries {
        return EmaPairSeries(
            ema9 = TechnicalIndicatorEngine.computeEmaSeries(closes, 9),
            ema21 = TechnicalIndicatorEngine.computeEmaSeries(closes, 21),
        )
    }

    fun calculateSupportResistance(
        candles: List<Candle>,
        currentPrice: Double,
    ): SupportResistanceSummary {
        val safePrice = currentPrice.takeIf { it.isFinite() } ?: 0.0
        val atr = TechnicalIndicatorEngine.computeAtr(candles, 14)

        return SupportResistanceDetector.detectZones(
            candles = candles,
            currentPrice = safePrice,
            atr = atr,
        )
    }

    fun evaluateFrame(
        candles: List<Candle>,
        ocrReading: OcrFrameReading,
        mode: AnalyzerMode,
        priceIsNormalizedFallback: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
    ): SignalAnalysisResult {

        val indicatorResult = SignalConfirmationEngine.evaluate(
            candles = candles,
            ocrReading = ocrReading,
            mode = mode,
            priceIsNormalizedFallback = priceIsNormalizedFallback,
            timestampMs = timestampMs,
        )

        val smc = SmartMoneySignalEngine.analyze(candles)
        val reversal = ReversalSignalEngine.analyze(candles)

        // Live engines share the same minimum data-quality gate, but retain
        // their own independent scores and analysis outputs.
        val unreliableLiveInput =
            mode != AnalyzerMode.SAMPLE_SCENARIO &&
                (
                    mode == AnalyzerMode.OCR_FALLBACK ||
                        candles.size < 25 ||
                        priceIsNormalizedFallback
                    )

        val smcSignal = if (unreliableLiveInput) SignalAction.WAIT else smc.signal
        val smcSummary = if (unreliableLiveInput) {
            "SMC WAIT: Need at least 25 reliable closed screen candles."
        } else {
            smc.decisionSummary
        }
        val reversalSignal = if (unreliableLiveInput) SignalAction.WAIT else reversal.signal
        val reversalSummary = if (unreliableLiveInput) {
            "Reversal WAIT: Need at least 25 reliable closed screen candles."
        } else {
            reversal.summary
        }

        return indicatorResult.copy(
            smcSignal = smcSignal,
            smcConfidencePercent = smc.confidencePercent,
            smcDecisionSummary = smcSummary,
            smcStructure = smc.structure,
            smcStructureBreakPrice = smc.structureBreakPrice,
            smcSwingHighPrice = smc.swingHighPrice,
            smcSwingLowPrice = smc.swingLowPrice,
            smcLiquiditySweep = smc.liquiditySweep,
            smcFvgDirection = smc.fvgDirection,
            smcFvgLowerPrice = smc.fvgLowerPrice,
            smcFvgUpperPrice = smc.fvgUpperPrice,
            smcFvgActive = smc.fvgActive,
            smcFvgStatus = smc.fvgStatus,
            smcFvgMitigationPercent = smc.fvgMitigationPercent,
            smcOrderBlockDirection = smc.orderBlockDirection,
            smcOrderBlockLowerPrice = smc.orderBlockLowerPrice,
            smcOrderBlockUpperPrice = smc.orderBlockUpperPrice,
            smcOrderBlockRetested = smc.orderBlockRetested,
            smcOrderBlockStatus = smc.orderBlockStatus,
            smcOrderBlockFresh = smc.orderBlockFresh,
            smcOrderBlockMitigated = smc.orderBlockMitigated,
            smcBullishPoints = smc.bullishPoints,
            smcBearishPoints = smc.bearishPoints,
            smcSummary = smc.summary,

            reversalSignal = reversalSignal,
            reversalConfidencePercent = reversal.confidencePercent,
            reversalPhase = if (unreliableLiveInput) "DATA REQUIRED" else reversal.phase,
            reversalEarlyWarning = reversal.earlyWarning && !unreliableLiveInput,
            reversalConfirmed = reversal.confirmed && !unreliableLiveInput,
            reversalSummary = reversalSummary,
        )
    }
}
