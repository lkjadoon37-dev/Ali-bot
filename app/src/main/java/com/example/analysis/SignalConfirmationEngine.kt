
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
    private const val MIN_REQUIRED_CANDLES = 12
    private const val ROLLOVER_DETECT_MAX_SECONDS = 10
    private const val NEW_CANDLE_MIN_SECONDS = 50

    private var lastSeenSeconds: Int? = null
    private var lastPairTimeframeKey: String? = null
    private var candleCounter: Long = 0L
    private var evaluatedCandleKey: String? = null

    @Synchronized
    private fun evaluateSignalWindow(
        countdownRaw: String?,
        pairName: String,
        timeframeLabel: String,
    ): Pair<Boolean, String> {

        val pairTfKey =
            "${pairName.trim().uppercase()}|${timeframeLabel.trim().uppercase()}"

        if (lastPairTimeframeKey != pairTfKey) {
            lastPairTimeframeKey = pairTfKey
            lastSeenSeconds = null
            evaluatedCandleKey = null
            candleCounter = 0L
        }

        val seconds = extractCountdownSeconds(countdownRaw)
            ?: return Pair(false, "Waiting for valid M1 candle countdown")

        val previousSeconds = lastSeenSeconds
        lastSeenSeconds = seconds

        // Startup is never a signal point.
        // Wait until a real M1 rollover is observed.
        if (previousSeconds == null) {
            return Pair(false, "Waiting for current candle to close")
        }

        val rolloverDetected =
            previousSeconds <= ROLLOVER_DETECT_MAX_SECONDS &&
                seconds >= NEW_CANDLE_MIN_SECONDS

        if (!rolloverDetected) {
            return Pair(false, "Waiting for M1 candle close ($seconds seconds left)")
        }

        candleCounter++
        val candleKey = "$pairTfKey#$candleCounter"

        if (evaluatedCandleKey == candleKey) {
            return Pair(false, "Signal already evaluated for this candle")
        }

        evaluatedCandleKey = candleKey
        return Pair(true, "New M1 candle opened; previous candle closed")
    }

    private fun extractCountdownSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null

        val cleaned = raw.trim()

        val mmSsMatch = Regex("""^00:([0-5]\d)$""")
            .matchEntire(cleaned)

        if (mmSsMatch != null) {
            return mmSsMatch.groupValues[1]
                .toIntOrNull()
                ?.takeIf { it in 0..59 }
        }

        val secondsMatch = Regex("""^([0-5]?\d)\s*[sS]$""")
            .matchEntire(cleaned)

        if (secondsMatch != null) {
            return secondsMatch.groupValues[1]
                .toIntOrNull()
                ?.takeIf { it in 0..59 }
        }

        return null
    }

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

        // SMART MONEY CONCEPTS
        // All SMC calculations use extracted screen candles.
        val smartMoney = SmartMoneyAnalyzer.analyze(candles)

        val smcBullConfirmed =
            smartMoney.bullishPoints >= 2 &&
                smartMoney.bullishPoints > smartMoney.bearishPoints

        val smcBearConfirmed =
            smartMoney.bearishPoints >= 2 &&
                smartMoney.bearishPoints > smartMoney.bullishPoints

        val lastCandle = candles.last()
        val prevCandle =
            if (candles.size >= 2) candles[candles.size - 2] else lastCandle

        val unreliableData =
            mode == AnalyzerMode.OCR_FALLBACK ||
                ocrReading.usedFallback ||
                candles.size < MIN_REQUIRED_CANDLES ||
                (
                    priceIsNormalizedFallback &&
                        mode != AnalyzerMode.SAMPLE_SCENARIO
                    )

        // 1. TREND STRUCTURE
        val trendBullish = trend == TrendDirection.BULLISH
        val trendBearish = trend == TrendDirection.BEARISH

        val trendScoreBull = if (trendBullish) 15 else 0
        val trendScoreBear = if (trendBearish) 15 else 0

        // 2. EMA 9 / EMA 21
        val freshBullCross =
            indicators.previousEma9 <= indicators.previousEma21 &&
                indicators.currentEma9 > indicators.currentEma21

        val emaBullAligned =
            indicators.currentEma9 > indicators.currentEma21 &&
                indicators.currentEma9 > indicators.previousEma9 &&
                indicators.currentEma21 >= indicators.previousEma21 &&
                lastCandle.close > indicators.currentEma21

        val freshBearCross =
            indicators.previousEma9 >= indicators.previousEma21 &&
                indicators.currentEma9 < indicators.currentEma21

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

        // 3. BOLLINGER BANDS
        val bb = indicators.bollinger

        val previousBbMiddle =
            indicators.bbMiddleSeries.getOrElse(candles.lastIndex - 1) {
                bb.middle
            }

        val reclaimedMidUp =
            prevCandle.close <= previousBbMiddle &&
                lastCandle.close > bb.middle

        val holdingAboveMid =
            lastCandle.close > bb.middle &&
                bb.percentB in 0.48..0.88

        val bouncedLowerBand =
            lastCandle.low <= bb.lower * 1.0005 &&
                lastCandle.close > bb.lower &&
                lastCandle.isBullish

        val brokeMidDown =
            prevCandle.close >= previousBbMiddle &&
                lastCandle.close < bb.middle

        val holdingBelowMid =
            lastCandle.close < bb.middle &&
                bb.percentB in 0.12..0.52

        val rejectedUpperBand =
            lastCandle.high >= bb.upper * 0.9995 &&
                lastCandle.close < bb.upper &&
                !lastCandle.isBullish

        val bbScoreBull = when {
            reclaimedMidUp || bouncedLowerBand -> 15
            holdingAboveMid -> 12
            lastCandle.close > bb.middle -> 7
            else -> 0
        }

        val bbScoreBear = when {
            brokeMidDown || rejectedUpperBand -> 15
            holdingBelowMid -> 12
            lastCandle.close < bb.middle -> 7
            else -> 0
        }

        // 4. SUPPORT / RESISTANCE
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

        // 5. CANDLESTICK PATTERN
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

        // 6. VOLUME
        val volumeConfirmed = indicators.volumeRatio >= 1.15

        val volumeScore = when {
            indicators.volumeRatio >= 1.35 -> 10
            indicators.volumeRatio >= 1.15 -> 8
            indicators.volumeRatio >= 0.95 -> 4
            else -> 0
        }

        // 7. OCR CLARITY
        val ocrPoints =
            (ocrReading.ocrClarityScore * 8.0).toInt().coerceIn(0, 8)

        val ocrClear =
            ocrReading.ocrClarityScore >= 0.55 &&
                !ocrReading.usedFallback

        val bullTotalRaw =
            trendScoreBull +
                emaScoreBull +
                bbScoreBull +
                srScoreBull +
                patternScoreBull +
                (if (lastCandle.isBullish) volumeScore else 0) +
                ocrPoints

        val bearTotalRaw =
            trendScoreBear +
                emaScoreBear +
                bbScoreBear +
                srScoreBear +
                patternScoreBear +
                (if (!lastCandle.isBullish) volumeScore else 0) +
                ocrPoints

        val isBullCandidate = bullTotalRaw >= bearTotalRaw

        val dominantRaw =
            if (isBullCandidate) bullTotalRaw else bearTotalRaw

        val opposingRaw =
            if (isBullCandidate) bearTotalRaw else bullTotalRaw

        val isChoppyOrDoji =
            trend == TrendDirection.SIDEWAYS &&
                pattern == CandlestickPattern.DOJI_INDECISION

        val isSqueezeChop =
            bb.bandwidthRatio < 0.00055 &&
                abs(indicators.currentEma9 - indicators.currentEma21) <
                indicators.atr * 0.15

        val hasDirectionConflict =
            opposingRaw >= 40 &&
                abs(bullTotalRaw - bearTotalRaw) < 22

        val cappedConfidence = when {
            unreliableData -> minOf(dominantRaw, 60)
            !ocrClear -> minOf(dominantRaw, 60)
            isChoppyOrDoji || isSqueezeChop -> minOf(dominantRaw, 58)
            hasDirectionConflict -> minOf(dominantRaw, 62)
            else -> dominantRaw.coerceIn(0, 100)
        }

        val (windowAllowed, windowReason) = evaluateSignalWindow(
            countdownRaw = ocrReading.candleCountdown,
            pairName = ocrReading.pairName,
            timeframeLabel = ocrReading.timeframeLabel,
        )

        // CALL / PUT REQUIRE SMC DIRECTION CONFIRMATION
        val rawCandidateSignal = when {
            cappedConfidence < THRESHOLD_PERCENT ->
                SignalAction.WAIT

            isBullCandidate &&
                (trendBullish || srScoreBull >= 12) &&
                emaScoreBull >= 9 &&
                smcBullConfirmed ->
                SignalAction.CALL

            !isBullCandidate &&
                (trendBearish || srScoreBear >= 12) &&
                emaScoreBear >= 9 &&
                smcBearConfirmed ->
                SignalAction.PUT

            else -> SignalAction.WAIT
        }

        // FINAL SAFETY GATE
        val finalSignal = when {
            unreliableData -> SignalAction.WAIT
            !ocrClear -> SignalAction.WAIT
            !windowAllowed -> SignalAction.WAIT
            else -> rawCandidateSignal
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

        val criteriaList = buildCriteriaList(
            isBullCandidate = isBullCandidate,
            trend = trend,
            trendScore = if (isBullCandidate) trendScoreBull else trendScoreBear,
            emaScore = if (isBullCandidate) emaScoreBull else emaScoreBear,
            ema9 = indicators.currentEma9,
            ema21 = indicators.currentEma21,
            freshCross = if (isBullCandidate) freshBullCross else freshBearCross,
            bbScore = if (isBullCandidate) bbScoreBull else bbScoreBear,
            bbMid = bb.middle,
            lastClose = lastCandle.close,
            srScore = if (isBullCandidate) srScoreBull else srScoreBear,
            wickSummary = wickRejection.statusSummary,
            pattern = pattern,
            patternScore =
                if (isBullCandidate) patternScoreBull else patternScoreBear,
            volumeRatio = indicators.volumeRatio,
            volumeScore =
                if (
                    (isBullCandidate && lastCandle.isBullish) ||
                    (!isBullCandidate && !lastCandle.isBullish)
                ) volumeScore else 0,
            volumeConfirmed = volumeConfirmed,
            ocrClarity = ocrReading.ocrClarityScore,
            ocrPoints = ocrPoints,
        ) + CriterionEvaluation(
            name = "SMC: BOS / CHoCH / Sweep / FVG / Order Block",
            detail =
                "${smartMoney.structure} | ${smartMoney.liquiditySweep} | " +
                    "FVG: ${smartMoney.fvg?.direction?.name ?: "NONE"} | " +
                    "OB: ${smartMoney.orderBlock?.direction?.name ?: "NONE"}",
            scoreEarned = maxOf(
                smartMoney.bullishPoints,
                smartMoney.bearishPoints,
            ).coerceAtMost(5),
            maxScore = 5,
            passed = smcBullConfirmed || smcBearConfirmed,
            bullishAligned = smcBullConfirmed,
            bearishAligned = smcBearConfirmed,
        )

        val summaryText = when (finalSignal) {
            SignalAction.CALL ->
                "CALL confirmed at $cappedConfidence% (>=65%): Bullish alignment$rejectionTag"

            SignalAction.PUT ->
                "PUT confirmed at $cappedConfidence% (>=65%): Bearish pressure$rejectionTag"

            SignalAction.WAIT -> when {
                unreliableData ->
                    "WAIT: Unreliable or fallback candle data. Waiting for real screen candles."

                !ocrClear ->
                    "WAIT ($cappedConfidence%): OCR clarity too low"

                !windowAllowed ->
                    "WAIT ($cappedConfidence%): $windowReason$rejectionTag"

                isChoppyOrDoji || isSqueezeChop ->
                    "WAIT ($cappedConfidence%): Choppy / sideways market$rejectionTag"

                hasDirectionConflict ->
                    "WAIT ($cappedConfidence%): Conflicting signals$rejectionTag"

                isBullCandidate && !smcBullConfirmed ->
                    "WAIT ($cappedConfidence%): Bullish SMC confirmation missing or bearish"

                !isBullCandidate && !smcBearConfirmed ->
                    "WAIT ($cappedConfidence%): Bearish SMC confirmation missing or bullish"

                else ->
                    "WAIT ($cappedConfidence%): Confirmation below 65%$rejectionTag"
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
        )
    }

    private fun buildCriteriaList(
        isBullCandidate: Boolean,
        trend: TrendDirection,
        trendScore: Int,
        emaScore: Int,
        ema9: Double,
        ema21: Double,
        freshCross: Boolean,
        bbScore: Int,
        bbMid: Double,
        lastClose: Double,
        srScore: Int,
        wickSummary: String,
        pattern: CandlestickPattern,
        patternScore: Int,
        volumeRatio: Double,
        volumeScore: Int,
        volumeConfirmed: Boolean,
        ocrClarity: Double,
        ocrPoints: Int,
    ): List<CriterionEvaluation> {

        val dirLabel = if (isBullCandidate) "Bullish" else "Bearish"

        return listOf(
            CriterionEvaluation(
                name = "Trend Structure",
                detail = "${trend.label} structure detected",
                scoreEarned = trendScore,
                maxScore = 15,
                passed = trendScore >= 12,
                bullishAligned = trend == TrendDirection.BULLISH,
                bearishAligned = trend == TrendDirection.BEARISH,
            ),
            CriterionEvaluation(
                name = "EMA 9 / EMA 21",
                detail = when {
                    freshCross -> "Fresh $dirLabel EMA 9/21 crossover confirmed"
                    ema9 > ema21 -> "EMA 9 above EMA 21"
                    else -> "EMA 9 below EMA 21"
                },
                scoreEarned = emaScore,
                maxScore = 20,
                passed = emaScore >= 14,
                bullishAligned = ema9 > ema21,
                bearishAligned = ema9 < ema21,
            ),
            CriterionEvaluation(
                name = "Bollinger Middle & Bands",
                detail = if (lastClose >= bbMid) {
                    "Price holding/reclaiming above BB middle"
                } else {
                    "Price holding/breaking below BB middle"
                },
                scoreEarned = bbScore,
                maxScore = 15,
                passed = bbScore >= 11,
                bullishAligned = lastClose >= bbMid,
                bearishAligned = lastClose < bbMid,
            ),
            CriterionEvaluation(
                name = "S/R Zone & Wick Rejection",
                detail = wickSummary,
                scoreEarned = srScore,
                maxScore = 20,
                passed = srScore >= 12,
                bullishAligned = isBullCandidate && srScore >= 12,
                bearishAligned = !isBullCandidate && srScore >= 12,
            ),
            CriterionEvaluation(
                name = "Candlestick Pattern",
                detail = pattern.displayName,
                scoreEarned = patternScore,
                maxScore = 12,
                passed = patternScore >= 9,
                bullishAligned = pattern.bias == TrendDirection.BULLISH,
                bearishAligned = pattern.bias == TrendDirection.BEARISH,
            ),
            CriterionEvaluation(
                name = "Volume Confirmation",
                detail = String.format(
                    "%.2fx avg volume (%s)",
                    volumeRatio,
                    if (volumeConfirmed) "Confirmed" else "Weak",
                ),
                scoreEarned = volumeScore,
                maxScore = 10,
                passed = volumeScore >= 7,
                bullishAligned = isBullCandidate && volumeConfirmed,
                bearishAligned = !isBullCandidate && volumeConfirmed,
            ),
            CriterionEvaluation(
                name = "OCR & Vision Clarity",
                detail = "Frame read clarity ${(ocrClarity * 100).toInt()}%",
                scoreEarned = ocrPoints,
                maxScore = 8,
                passed = ocrClarity >= 0.55,
                bullishAligned = ocrClarity >= 0.55,
                bearishAligned = ocrClarity >= 0.55,
            ),
        )
    }
}
