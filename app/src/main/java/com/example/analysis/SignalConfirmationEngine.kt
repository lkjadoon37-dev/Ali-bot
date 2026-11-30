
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
    private const val MIN_REQUIRED_CANDLES = 50
    private const val MIN_SIGNAL_SECOND = 32
    private const val MAX_SIGNAL_SECOND = 59

    private var lastSeenSeconds: Int? = null
    private var lastPairTimeframeKey: String? = null
    private var candleCounter: Long = 0L
    private var evaluatedCandleKey: String? = null

    @Synchronized
    private fun evaluateSignalWindow(
        countdownRaw: String?,
        pairName: String,
        timeframeLabel: String,
        mode: AnalyzerMode,
    ): Pair<Boolean, String> {

        val seconds = extractCountdownSeconds(countdownRaw)
            ?: return Pair(false, "Waiting for valid M1 candle countdown")

        // Sample scenarios use the countdown window directly.
        // This keeps demo/test results independent from live timer history.
        if (mode == AnalyzerMode.SAMPLE_SCENARIO) {
            return if (seconds in MIN_SIGNAL_SECOND..MAX_SIGNAL_SECOND) {
                Pair(true, "M1 signal window active ($seconds seconds left)")
            } else {
                Pair(false, "Waiting for signal window (32–59 seconds)")
            }
        }

        val pairTfKey =
            "${pairName.trim().uppercase()}|${timeframeLabel.trim().uppercase()}"

        if (lastPairTimeframeKey != pairTfKey) {
            lastPairTimeframeKey = pairTfKey
            lastSeenSeconds = null
            evaluatedCandleKey = null
            candleCounter = 0L
        }

        val previousSeconds = lastSeenSeconds
        lastSeenSeconds = seconds

        // A countdown jump from 31 or less back into the 32–59
        // range indicates that a new M1 candle has started.
        val newCandleDetected =
            previousSeconds == null ||
                (
                    previousSeconds < MIN_SIGNAL_SECOND &&
                        seconds >= MIN_SIGNAL_SECOND
                    )

        if (newCandleDetected) {
            candleCounter++
        }

        if (seconds !in MIN_SIGNAL_SECOND..MAX_SIGNAL_SECOND) {
            return Pair(
                false,
                "Waiting for signal window (32–59 seconds; $seconds seconds left)"
            )
        }

        val candleKey = "$pairTfKey#$candleCounter"

        if (evaluatedCandleKey == candleKey) {
            return Pair(false, "Signal already evaluated for this candle")
        }

        evaluatedCandleKey = candleKey

        return Pair(true, "M1 signal window active ($seconds seconds left)")
    }

    private fun extractCountdownSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null

        val cleaned = raw.trim()

        val mmSsMatch =
            Regex("""^00:([0-5]\d)$""").matchEntire(cleaned)

        if (mmSsMatch != null) {
            return mmSsMatch.groupValues[1]
                .toIntOrNull()
                ?.takeIf { it in 0..59 }
        }

        val secondsMatch =
            Regex("""^([0-5]?\d)\s*[sS]$""").matchEntire(cleaned)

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

        val smartMoney = SmartMoneyAnalyzer.analyze(candles)

        val smcBullConfirmed =
            smartMoney.bullishPoints >= 2 &&
                smartMoney.bullishPoints > smartMoney.bearishPoints

        val smcBearConfirmed =
            smartMoney.bearishPoints >= 2 &&
                smartMoney.bearishPoints > smartMoney.bullishPoints

        val lastCandle = candles.last()

        val prevCandle =
            if (candles.size >= 2) candles[candles.size - 2]
            else lastCandle

        val unreliableData =
            mode == AnalyzerMode.OCR_FALLBACK ||
                ocrReading.usedFallback ||
                (mode != AnalyzerMode.SAMPLE_SCENARIO &&
    candles.size < MIN_REQUIRED_CANDLES) ||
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

        // 3. EMA 50 TREND FILTER
        val ema50Bull =
            lastCandle.close > indicators.currentEma50 &&
                indicators.currentEma50 >= indicators.previousEma50

        val ema50Bear =
            lastCandle.close < indicators.currentEma50 &&
                indicators.currentEma50 <= indicators.previousEma50

        val ema50ScoreBull = if (ema50Bull) 10 else 0
        val ema50ScoreBear = if (ema50Bear) 10 else 0

        // 4. RSI 14
        val rsi = indicators.rsi14

        val rsiBull =
            rsi >= 50.0 && rsi <= 70.0

        val rsiBear =
            rsi >= 30.0 && rsi < 50.0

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

        // 5. MACD 12 / 26 / 9
        val macdBull =
            indicators.macdLine > indicators.macdSignal &&
                indicators.macdHistogram > 0.0

        val macdBear =
            indicators.macdLine < indicators.macdSignal &&
                indicators.macdHistogram < 0.0

        val macdScoreBull = if (macdBull) 10 else 0
        val macdScoreBear = if (macdBear) 10 else 0

        // 6. SUPPORT / RESISTANCE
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

        // 7. CANDLESTICK PATTERN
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

        // 8. OCR CLARITY
        val ocrPoints =
            (ocrReading.ocrClarityScore * 8.0)
                .toInt()
                .coerceIn(0, 8)

        val ocrClear =
            ocrReading.ocrClarityScore >= 0.55 &&
                !ocrReading.usedFallback

        // TOTAL SCORE: 105 MAXIMUM
        val bullTotalRaw =
            trendScoreBull +
                emaScoreBull +
                ema50ScoreBull +
                rsiScoreBull +
                macdScoreBull +
                srScoreBull +
                patternScoreBull +
                ocrPoints

        val bearTotalRaw =
            trendScoreBear +
                emaScoreBear +
                ema50ScoreBear +
                rsiScoreBear +
                macdScoreBear +
                srScoreBear +
                patternScoreBear +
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

        val (windowAllowed, windowReason) = evaluateSignalWindow(
            countdownRaw = ocrReading.candleCountdown,
            pairName = ocrReading.pairName,
            timeframeLabel = ocrReading.timeframeLabel,
            mode = mode,
        )

        // CALL / PUT REQUIRE TREND, EMA, RSI, MACD AND SMC ALIGNMENT
        val rawCandidateSignal = when {
            cappedConfidence < THRESHOLD_PERCENT ->
                SignalAction.WAIT

            isBullCandidate &&
                (trendBullish || srScoreBull >= 12) &&
                emaScoreBull >= 9 &&
                ema50Bull &&
                rsiBull &&
                macdBull &&
                smcBullConfirmed ->
                SignalAction.CALL

            !isBullCandidate &&
                (trendBearish || srScoreBear >= 12) &&
                emaScoreBear >= 9 &&
                ema50Bear &&
                rsiBear &&
                macdBear &&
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
                name = "EMA 50 Trend Filter",
                detail = if (ema50Bull) {
                    "Price above rising EMA 50"
                } else if (ema50Bear) {
                    "Price below falling EMA 50"
                } else {
                    "EMA 50 trend not confirmed"
                },
                scoreEarned = if (isBullCandidate) ema50ScoreBull else ema50ScoreBear,
                maxScore = 10,
                passed = if (isBullCandidate) ema50Bull else ema50Bear,
                bullishAligned = ema50Bull,
                bearishAligned = ema50Bear,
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
            ),
        )

        val summaryText = when (finalSignal) {
            SignalAction.CALL ->
                "CALL confirmed at $cappedConfidence%: EMA 9/21/50 + RSI + MACD + SMC$rejectionTag"

            SignalAction.PUT ->
                "PUT confirmed at $cappedConfidence%: EMA 9/21/50 + RSI + MACD + SMC$rejectionTag"

            SignalAction.WAIT -> when {
                unreliableData ->
                    "WAIT: Need at least 50 reliable screen candles."

                !ocrClear ->
                    "WAIT ($cappedConfidence%): OCR clarity too low"

                !windowAllowed ->
                    "WAIT ($cappedConfidence%): $windowReason$rejectionTag"

                isChoppyOrDoji || isEmaChop ->
                    "WAIT ($cappedConfidence%): Choppy / sideways market$rejectionTag"

                hasDirectionConflict ->
                    "WAIT ($cappedConfidence%): Conflicting signals$rejectionTag"

                isBullCandidate && !ema50Bull ->
                    "WAIT ($cappedConfidence%): EMA 50 bullish trend not confirmed"

                !isBullCandidate && !ema50Bear ->
                    "WAIT ($cappedConfidence%): EMA 50 bearish trend not confirmed"

                isBullCandidate && !rsiBull ->
                    "WAIT ($cappedConfidence%): RSI bullish confirmation missing"

                !isBullCandidate && !rsiBear ->
                    "WAIT ($cappedConfidence%): RSI bearish confirmation missing"

                isBullCandidate && !macdBull ->
                    "WAIT ($cappedConfidence%): MACD bullish confirmation missing"

                !isBullCandidate && !macdBear ->
                    "WAIT ($cappedConfidence%): MACD bearish confirmation missing"

                isBullCandidate && !smcBullConfirmed ->
                    "WAIT ($cappedConfidence%): Bullish SMC confirmation missing"

                !isBullCandidate && !smcBearConfirmed ->
                    "WAIT ($cappedConfidence%): Bearish SMC confirmation missing"

                else ->
                    "WAIT ($cappedConfidence%): Full confirmation below 65%$rejectionTag"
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
}
