package com.example.analysis

import com.example.model.AnalyzerMode
import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.CriterionEvaluation
import com.example.model.OcrFrameReading
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import com.example.model.TrendDirection
import kotlin.math.abs

object SignalConfirmationEngine {

    private const val THRESHOLD_PERCENT = 65
    private const val MIN_REQUIRED_CANDLES = 25

    fun evaluate(
        candles: List<Candle>,
        ocrReading: OcrFrameReading,
        mode: AnalyzerMode,
        priceIsNormalizedFallback: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
    ): SignalAnalysisResult {

        require(candles.isNotEmpty()) {
            "At least one candle is required for signal evaluation"
        }

        val indicators = TechnicalIndicatorEngine.analyze(candles)

        val currentPrice =
            ocrReading.currentPrice
                ?.takeIf { it.isFinite() && it > 0.0 }
                ?: candles.last().close

        val srSummary = SupportResistanceDetector.detectZones(
            candles = candles,
            currentPrice = currentPrice,
            atr = indicators.atr,
        )

        val pattern = PriceActionAnalyzer.detectPattern(candles)

        val wickRejection = PriceActionAnalyzer.analyzeWickRejection(
            candles = candles,
            srSummary = srSummary,
            atr = indicators.atr,
        )

        val trend = PriceActionAnalyzer.detectTrend(
            candles = candles,
            ema9 = indicators.currentEma9,
            prevEma9 = indicators.previousEma9,
            ema21 = indicators.currentEma21,
            prevEma21 = indicators.previousEma21,
            atr = indicators.atr,
        )

        val smartMoney = SmartMoneyAnalyzer.analyze(candles)
        val divergence = MomentumDivergenceAnalyzer.analyze(candles)
        val trendBias = TrendBiasAnalyzer.analyze(indicators)

        val smcBullConfirmed =
            smartMoney.bullishPoints >= 2 &&
                smartMoney.bullishPoints > smartMoney.bearishPoints

        val smcBearConfirmed =
            smartMoney.bearishPoints >= 2 &&
                smartMoney.bearishPoints > smartMoney.bullishPoints

        val smcScoreBull = smartMoney.bullishPoints.coerceIn(0, 10)
        val smcScoreBear = smartMoney.bearishPoints.coerceIn(0, 10)

        val lastCandle = candles.last()

        val unreliableData =
            mode == AnalyzerMode.OCR_FALLBACK ||
                ocrReading.usedFallback ||
                (
                    mode != AnalyzerMode.SAMPLE_SCENARIO &&
                        candles.size < MIN_REQUIRED_CANDLES
                    ) ||
                (
                    priceIsNormalizedFallback &&
                        mode != AnalyzerMode.SAMPLE_SCENARIO
                    )

        val trendBullish = trend == TrendDirection.BULLISH
        val trendBearish = trend == TrendDirection.BEARISH

        val trendScoreBull = if (trendBullish) 15 else 0
        val trendScoreBear = if (trendBearish) 15 else 0

        val freshBullCross =
            indicators.previousEma9 <= indicators.previousEma21 &&
                indicators.currentEma9 > indicators.currentEma21

        val freshBearCross =
            indicators.previousEma9 >= indicators.previousEma21 &&
                indicators.currentEma9 < indicators.currentEma21

        val emaBullAligned =
            indicators.currentEma9 > indicators.currentEma21 &&
                indicators.currentEma9 > indicators.previousEma9 &&
                indicators.currentEma21 >= indicators.previousEma21 &&
                lastCandle.close > indicators.currentEma21

        val emaBearAligned =
            indicators.currentEma9 < indicators.currentEma21 &&
                indicators.currentEma9 < indicators.previousEma9 &&
                indicators.currentEma21 <= indicators.previousEma21 &&
                lastCandle.close < indicators.currentEma21

        val emaScoreBull = when {
            freshBullCross && emaBullAligned -> 20
            emaBullAligned -> 17
            indicators.currentEma9 > indicators.currentEma21 -> 9
            else -> 0
        }

        val emaScoreBear = when {
            freshBearCross && emaBearAligned -> 20
            emaBearAligned -> 17
            indicators.currentEma9 < indicators.currentEma21 -> 9
            else -> 0
        }

        val rsi = indicators.rsi14

        val rsiBull = rsi >= 50.0 && rsi <= 70.0
        val rsiBear = rsi >= 30.0 && rsi < 50.0

        val rsiScoreBull = when {
            rsi in 55.0..65.0 -> 10
            rsiBull -> 7
            else -> 0
        }

        val rsiScoreBear = when {
            rsi in 35.0..45.0 -> 10
            rsiBear -> 7
            else -> 0
        }

        val macdBull =
            indicators.macdLine > indicators.macdSignal &&
                indicators.macdHistogram > 0.0

        val macdBear =
            indicators.macdLine < indicators.macdSignal &&
                indicators.macdHistogram < 0.0

        val macdScoreBull = if (macdBull) 10 else 0
        val macdScoreBear = if (macdBear) 10 else 0

        // Stochastic 14/3/3 confirmation.
        val stochasticK = indicators.currentStochasticK
        val stochasticD = indicators.currentStochasticD
        val previousStochasticK = indicators.previousStochasticK
        val previousStochasticD = indicators.previousStochasticD

        val stochasticBull =
            stochasticK > stochasticD &&
                stochasticK > previousStochasticK &&
                stochasticK < 80.0

        val stochasticBear =
            stochasticK < stochasticD &&
                stochasticK < previousStochasticK &&
                stochasticK > 20.0

        val freshStochasticBullCross =
            previousStochasticK <= previousStochasticD &&
                stochasticK > stochasticD &&
                stochasticK < 80.0

        val freshStochasticBearCross =
            previousStochasticK >= previousStochasticD &&
                stochasticK < stochasticD &&
                stochasticK > 20.0

        val stochasticScoreBull = when {
            freshStochasticBullCross -> 8
            stochasticBull -> 5
            else -> 0
        }

        val stochasticScoreBear = when {
            freshStochasticBearCross -> 8
            stochasticBear -> 5
            else -> 0
        }

        val srScoreBull = when {
            wickRejection.hasBullishLowerWick &&
                wickRejection.nearSupportZone != null -> 20

            wickRejection.nearSupportZone != null &&
                lastCandle.isBullish -> 12

            wickRejection.nearSupportZone != null -> 8
            else -> 0
        }

        val srScoreBear = when {
            wickRejection.hasBearishUpperWick &&
                wickRejection.nearResistanceZone != null -> 20

            wickRejection.nearResistanceZone != null &&
                !lastCandle.isBullish -> 12

            wickRejection.nearResistanceZone != null -> 8
            else -> 0
        }

        val patternScoreBull = when (pattern) {
            CandlestickPattern.HAMMER,
            CandlestickPattern.BULLISH_ENGULFING -> 12

            CandlestickPattern.BULLISH_MOMENTUM -> 10

            CandlestickPattern.NEUTRAL ->
                if (lastCandle.isBullish) 5 else 0

            else -> 0
        }

        val patternScoreBear = when (pattern) {
            CandlestickPattern.SHOOTING_STAR,
            CandlestickPattern.BEARISH_ENGULFING -> 12

            CandlestickPattern.BEARISH_MOMENTUM -> 10

            CandlestickPattern.NEUTRAL ->
                if (!lastCandle.isBullish) 5 else 0

            else -> 0
        }

        val divergenceScoreBull = divergence.bullishScore
        val divergenceScoreBear = divergence.bearishScore

        val trendBiasScoreBull = trendBias.bullishScore
        val trendBiasScoreBear = trendBias.bearishScore

        val ocrPoints =
            (ocrReading.ocrClarityScore * 8.0)
                .toInt()
                .coerceIn(0, 8)

        val ocrClear =
            ocrReading.ocrClarityScore >= 0.55 &&
                !ocrReading.usedFallback

        val bullTotalRaw =
            trendScoreBull +
                emaScoreBull +
                rsiScoreBull +
                macdScoreBull +
                stochasticScoreBull +
                srScoreBull +
                patternScoreBull +
                divergenceScoreBull +
                trendBiasScoreBull +
                smcScoreBull +
                ocrPoints

        val bearTotalRaw =
            trendScoreBear +
                emaScoreBear +
                rsiScoreBear +
                macdScoreBear +
                stochasticScoreBear +
                srScoreBear +
                patternScoreBear +
                divergenceScoreBear +
                trendBiasScoreBear +
                smcScoreBear +
                ocrPoints

        val isBullCandidate = bullTotalRaw >= bearTotalRaw

        val dominantRaw =
            if (isBullCandidate) bullTotalRaw else bearTotalRaw

        val opposingRaw =
            if (isBullCandidate) bearTotalRaw else bullTotalRaw

        val isChoppyOrDoji =
            trend == TrendDirection.SIDEWAYS &&
                pattern == CandlestickPattern.DOJI_INDECISION

        val emaSpread = abs(
            indicators.currentEma9 - indicators.currentEma21
        )

        val isEmaChop =
            indicators.atr > 0.0 &&
                emaSpread < indicators.atr * 0.15 &&
                trend == TrendDirection.SIDEWAYS

        val hasDirectionConflict =
            opposingRaw >= 40 &&
                abs(bullTotalRaw - bearTotalRaw) < 22

        val cappedConfidence = when {
            unreliableData -> minOf(dominantRaw, 60)
            !ocrClear -> minOf(dominantRaw, 60)
            isChoppyOrDoji || isEmaChop -> minOf(dominantRaw, 58)
            hasDirectionConflict -> minOf(dominantRaw, 62)
            else -> dominantRaw.coerceIn(0, 100)
        }

        val countdownAllowsEntry =
            countdownAllowsEntry(ocrReading.candleCountdown)

        val bullStructureSupport =
            (if (trendBullish) 1 else 0) +
                (if (emaScoreBull >= 9) 1 else 0) +
                (if (srScoreBull >= 12) 1 else 0) +
                (if (patternScoreBull >= 10) 1 else 0) +
                (if (smcScoreBull > smcScoreBear) 1 else 0) +
                (if (macdBull || rsiBull) 1 else 0) +
                (if (stochasticBull) 1 else 0)

        val bearStructureSupport =
            (if (trendBearish) 1 else 0) +
                (if (emaScoreBear >= 9) 1 else 0) +
                (if (srScoreBear >= 12) 1 else 0) +
                (if (patternScoreBear >= 10) 1 else 0) +
                (if (smcScoreBear > smcScoreBull) 1 else 0) +
                (if (macdBear || rsiBear) 1 else 0) +
                (if (stochasticBear) 1 else 0)

        val rawCandidateSignal = when {
            !countdownAllowsEntry ->
                SignalAction.WAIT

            cappedConfidence < THRESHOLD_PERCENT ->
                SignalAction.WAIT

            isBullCandidate &&
                bullStructureSupport >= 2 &&
                bullTotalRaw - bearTotalRaw >= 8 ->
                SignalAction.CALL

            !isBullCandidate &&
                bearStructureSupport >= 2 &&
                bearTotalRaw - bullTotalRaw >= 8 ->
                SignalAction.PUT

            else ->
                SignalAction.WAIT
        }

        val finalSignal = when {
            unreliableData -> SignalAction.WAIT
            !ocrClear -> SignalAction.WAIT
            else -> rawCandidateSignal
        }

        val fvg = smartMoney.fvg
        val orderBlock = smartMoney.orderBlock

        val fvgStatus = fvg?.status ?: "None"
        val fvgMitigation = fvg?.mitigationPercent ?: 0.0

        val orderBlockStatus = orderBlock?.status ?: "None"
        val orderBlockFresh = orderBlock?.isFresh ?: false
        val orderBlockMitigated = orderBlock?.isMitigated ?: false

        val fvgDetail = if (fvg != null) {
            "${fvg.direction.name} $fvgStatus " +
                "(${String.format("%.1f", fvgMitigation)}% mitigated)"
        } else {
            "No active FVG"
        }

        val orderBlockDetail = if (orderBlock != null) {
            "${orderBlock.direction.name} $orderBlockStatus"
        } else {
            "No active Order Block"
        }

        val rejectionZone =
            wickRejection.nearResistanceZone
                ?: wickRejection.nearSupportZone

        val rejectionTag = rejectionZone?.let {
            val decimals = if (currentPrice > 50.0) 3 else 5
            " | Rejection Zone: ${it.type.name} @ ${
                String.format("%.${decimals}f", it.price)
            }"
        } ?: ""

        val criteriaList = listOf(
            CriterionEvaluation(
                name = "Trend Structure",
                detail = "${trend.label} structure detected",
                scoreEarned = if (isBullCandidate) trendScoreBull else trendScoreBear,
                maxScore = 15,
                passed = if (isBullCandidate) trendBullish else trendBearish,
                bullishAligned = trendBullish,
                bearishAligned = trendBearish,
            ),
            CriterionEvaluation(
                name = "EMA 9 / EMA 21",
                detail = when {
                    freshBullCross -> "Fresh bullish EMA 9/21 crossover"
                    freshBearCross -> "Fresh bearish EMA 9/21 crossover"
                    indicators.currentEma9 > indicators.currentEma21 ->
                        "EMA 9 above EMA 21"
                    else -> "EMA 9 below EMA 21"
                },
                scoreEarned = if (isBullCandidate) emaScoreBull else emaScoreBear,
                maxScore = 20,
                passed = if (isBullCandidate) emaBullAligned else emaBearAligned,
                bullishAligned = emaBullAligned,
                bearishAligned = emaBearAligned,
            ),
            CriterionEvaluation(
                name = "EMA 21 / EMA 50 Trend Bias",
                detail = trendBias.summary,
                scoreEarned = if (isBullCandidate) trendBiasScoreBull else trendBiasScoreBear,
                maxScore = 5,
                passed = if (isBullCandidate) trendBias.bullish else trendBias.bearish,
                bullishAligned = trendBias.bullish,
                bearishAligned = trendBias.bearish,
            ),
            CriterionEvaluation(
                name = "RSI 14",
                detail = String.format("RSI %.1f", rsi),
                scoreEarned = if (isBullCandidate) rsiScoreBull else rsiScoreBear,
                maxScore = 10,
                passed = if (isBullCandidate) rsiBull else rsiBear,
                bullishAligned = rsiBull,
                bearishAligned = rsiBear,
            ),
            CriterionEvaluation(
                name = "Stochastic 14/3/3",
                detail = String.format(
                    "K %.1f / D %.1f",
                    indicators.currentStochasticK,
                    indicators.currentStochasticD
                ),
                scoreEarned = if (isBullCandidate) stochasticScoreBull else stochasticScoreBear,
                maxScore = 8,
                passed = if (isBullCandidate) stochasticBull else stochasticBear,
                bullishAligned = stochasticBull,
                bearishAligned = stochasticBear,
            ),
            CriterionEvaluation(
                name = "RSI / Stochastic Divergence",
                detail = divergence.summary,
                scoreEarned = if (isBullCandidate) divergenceScoreBull else divergenceScoreBear,
                maxScore = 10,
                passed = divergence.bullish || divergence.bearish,
                bullishAligned = divergence.bullish,
                bearishAligned = divergence.bearish,
            ),
            CriterionEvaluation(
                name = "MACD 12/26/9",
                detail = if (macdBull) {
                    "MACD bullish; histogram positive"
                } else if (macdBear) {
                    "MACD bearish; histogram negative"
                } else {
                    "MACD direction not confirmed"
                },
                scoreEarned = if (isBullCandidate) macdScoreBull else macdScoreBear,
                maxScore = 10,
                passed = if (isBullCandidate) macdBull else macdBear,
                bullishAligned = macdBull,
                bearishAligned = macdBear,
            ),
            CriterionEvaluation(
                name = "S/R Zone & Wick Rejection",
                detail = wickRejection.statusSummary,
                scoreEarned = if (isBullCandidate) srScoreBull else srScoreBear,
                maxScore = 20,
                passed = if (isBullCandidate) srScoreBull >= 12 else srScoreBear >= 12,
                bullishAligned = srScoreBull >= 12,
                bearishAligned = srScoreBear >= 12,
            ),
            CriterionEvaluation(
                name = "Candlestick Pattern",
                detail = pattern.displayName,
                scoreEarned = if (isBullCandidate) patternScoreBull else patternScoreBear,
                maxScore = 12,
                passed = if (isBullCandidate) patternScoreBull >= 9 else patternScoreBear >= 9,
                bullishAligned = pattern.bias == TrendDirection.BULLISH,
                bearishAligned = pattern.bias == TrendDirection.BEARISH,
            ),
            CriterionEvaluation(
                name = "OCR & Vision Clarity",
                detail = "Frame read clarity ${(ocrReading.ocrClarityScore * 100).toInt()}%",
                scoreEarned = ocrPoints,
                maxScore = 8,
                passed = ocrClear,
                bullishAligned = ocrClear,
                bearishAligned = ocrClear,
            ),
            CriterionEvaluation(
                name = "SMC: BOS / CHoCH / Sweep / FVG / Order Block",
                detail =
                    "${smartMoney.structure} @ ${
                        smartMoney.structureBreakPrice ?: "N/A"
                    } | ${smartMoney.liquiditySweep} | " +
                        "FVG: $fvgDetail | OB: $orderBlockDetail",
                scoreEarned = if (isBullCandidate) smcScoreBull else smcScoreBear,
                maxScore = 10,
                passed = smcBullConfirmed || smcBearConfirmed,
                bullishAligned = smcBullConfirmed,
                bearishAligned = smcBearConfirmed,
            ),
        )

        val summaryText = when (finalSignal) {
            SignalAction.CALL ->
                "CALL confirmed at $cappedConfidence%: M1 bullish weighted setup$rejectionTag"

            SignalAction.PUT ->
                "PUT confirmed at $cappedConfidence%: M1 bearish weighted setup$rejectionTag"

            SignalAction.WAIT -> when {
                unreliableData ->
                    "WAIT: Need at least 25 reliable screen candles."

                !ocrClear ->
                    "WAIT ($cappedConfidence%): OCR clarity too low"

                !countdownAllowsEntry ->
                    "WAIT ($cappedConfidence%): M1 countdown unavailable or entry window closing"

                isChoppyOrDoji || isEmaChop ->
                    "WAIT ($cappedConfidence%): Choppy / sideways market$rejectionTag"

                hasDirectionConflict ->
                    "WAIT ($cappedConfidence%): Conflicting signals$rejectionTag"

                else ->
                    "WAIT ($cappedConfidence%): M1 setup score below required threshold$rejectionTag"
            }
        }

        return SignalAnalysisResult(
            timestampMs = timestampMs,
            mode = mode,
            pairName = ocrReading.pairName,
            isOtc = ocrReading.isOtc,
            currentPrice = currentPrice,
            priceIsNormalizedFallback = priceIsNormalizedFallback,
            timeframeLabel = ocrReading.timeframeLabel,
            candleCountdown = ocrReading.candleCountdown,
            trend = trend,
            signal = finalSignal,
            confidencePercent = cappedConfidence,
            thresholdPercent = THRESHOLD_PERCENT,
            pattern = pattern,
            wickRejection = wickRejection,
            indicators = indicators,
            srSummary = srSummary,
            candles = candles,
            criteria = criteriaList,
            decisionSummary = summaryText,
            ocrClarityScore = ocrReading.ocrClarityScore,

            smcStructure = smartMoney.structure,
            smcStructureBreakPrice = smartMoney.structureBreakPrice,
            smcSwingHighPrice = smartMoney.swingHighPrice,
            smcSwingLowPrice = smartMoney.swingLowPrice,

            smcLiquiditySweep = smartMoney.liquiditySweep,
            smcFvgDirection = fvg?.direction?.name ?: "None",
            smcFvgLowerPrice = fvg?.lowerPrice,
            smcFvgUpperPrice = fvg?.upperPrice,
            smcFvgActive = fvg?.isActive ?: false,
            smcFvgStatus = fvgStatus,
            smcFvgMitigationPercent = fvgMitigation,

            smcOrderBlockDirection =
                orderBlock?.direction?.name ?: "None",
            smcOrderBlockLowerPrice =
                orderBlock?.lowerPrice,
            smcOrderBlockUpperPrice =
                orderBlock?.upperPrice,
            smcOrderBlockRetested =
                orderBlock?.isRetested ?: false,
            smcOrderBlockStatus = orderBlockStatus,
            smcOrderBlockFresh = orderBlockFresh,
            smcOrderBlockMitigated = orderBlockMitigated,

            smcBullishPoints = smartMoney.bullishPoints,
            smcBearishPoints = smartMoney.bearishPoints,
            smcSummary = smartMoney.summary,
        )
    }

    private fun countdownAllowsEntry(countdown: String?): Boolean {
        if (countdown.isNullOrBlank()) return false

        val parts = countdown.trim().split(':')
        if (parts.size != 2) return false

        val minutes = parts[0].toIntOrNull() ?: return false
        val seconds = parts[1].toIntOrNull() ?: return false

        if (minutes < 0 || seconds !in 0..59) return false

        return minutes * 60 + seconds >= 32
    }
}
