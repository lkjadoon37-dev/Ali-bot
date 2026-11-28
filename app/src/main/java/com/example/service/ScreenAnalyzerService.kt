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
  private const val MIN_SIGNAL_SECOND = 32
  private const val MAX_SIGNAL_SECOND = 59

  private var lockedCandleKey: String? = null
  private var lastSeenSeconds: Int? = null
  private var candleCounter: Long = 0L

  @Synchronized
  private fun isWithinSignalWindowAndUnlocked(
    countdownRaw: String?,
    pairName: String,
    timeframeLabel: String,
  ): Pair<Boolean, String> {
    val seconds = extractCountdownSeconds(countdownRaw)
      ?: return Pair(false, "Waiting for valid candle countdown (59s–32s window)")

    val prevSec = lastSeenSeconds
    // Detect new 1-minute candle when countdown jumps upward (e.g., 02 -> 59)
    if (prevSec != null && seconds > prevSec + 2) {
      candleCounter++
      lockedCandleKey = null
    }
    lastSeenSeconds = seconds

    val currentCandleKey = "$pairName|$timeframeLabel|$candleCounter"

    if (lockedCandleKey == currentCandleKey) {
      return Pair(false, "Signal locked for current candle (${seconds}s remaining)")
    }

    if (seconds > MAX_SIGNAL_SECOND) {
      return Pair(false, "Countdown ${seconds}s above 59s window")
    }

    if (seconds < MIN_SIGNAL_SECOND) {
      // Lock this candle once countdown goes below 32 seconds
      lockedCandleKey = currentCandleKey
      return Pair(false, "Signal window closed below 32s (${seconds}s left) — locked till next candle")
    }

    return Pair(true, "Window open (${seconds}s remaining, 59s–32s active)")
  }

  private fun extractCountdownSeconds(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val trimmed = raw.trim()
    // Supports formats like "00:45", "45s", "45"
    val parts = trimmed.split(":")
    val candidate = if (parts.size == 2) parts[1] else parts[0]
    val digitsOnly = candidate.filter { it.isDigit() }
    if (digitsOnly.isEmpty()) return null
    val value = digitsOnly.toIntOrNull() ?: return null
    return value.coerceIn(0, 59)
  }

  fun evaluate(
    candles: List<Candle>,
    ocrReading: OcrFrameReading,
    mode: AnalyzerMode,
    priceIsNormalizedFallback: Boolean,
    timestampMs: Long = System.currentTimeMillis(),
  ): SignalAnalysisResult {
    require(candles.isNotEmpty()) { "At least 1 candle is required for signal evaluation" }

    val indicators = TechnicalIndicatorEngine.analyze(candles)
    val currentPrice = ocrReading.currentPrice ?: candles.last().close
    val srSummary = SupportResistanceDetector.detectZones(candles, currentPrice, indicators.atr)
    val pattern = PriceActionAnalyzer.detectPattern(candles)
    val wickRejection = PriceActionAnalyzer.analyzeWickRejection(candles, srSummary, indicators.atr)
    val trend =
      PriceActionAnalyzer.detectTrend(
        candles = candles,
        ema9 = indicators.currentEma9,
        prevEma9 = indicators.previousEma9,
        ema21 = indicators.currentEma21,
        prevEma21 = indicators.previousEma21,
        atr = indicators.atr,
      )

    val lastCandle = candles.last()
    val prevCandle = if (candles.size >= 2) candles[candles.size - 2] else lastCandle

    // 1. Trend Structure (Max 15)
    val trendBullish = trend == TrendDirection.BULLISH
    val trendBearish = trend == TrendDirection.BEARISH
    val trendScoreBull = if (trendBullish) 15 else 0
    val trendScoreBear = if (trendBearish) 15 else 0

    // 2. EMA 9 / EMA 21 Alignment & Momentum Crossover (Max 20)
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

    val emaScoreBull =
      when {
        freshBullCross && emaBullAligned -> 20
        emaBullAligned -> 17
        indicators.currentEma9 > indicators.currentEma21 -> 9
        else -> 0
      }
    val emaScoreBear =
      when {
        freshBearCross && emaBearAligned -> 20
        emaBearAligned -> 17
        indicators.currentEma9 < indicators.currentEma21 -> 9
        else -> 0
      }

    // 3. Bollinger Bands Middle Line & Band Interaction (Max 15)
    val bb = indicators.bollinger
    val reclaimedMidUp =
      prevCandle.close <= indicators.bbMiddleSeries.getOrElse(candles.lastIndex - 1) { bb.middle } &&
        lastCandle.close > bb.middle
    val holdingAboveMid = lastCandle.close > bb.middle && bb.percentB in 0.48..0.88
    val bouncedLowerBand =
      lastCandle.low <= bb.lower * 1.0005 && lastCandle.close > bb.lower && lastCandle.isBullish

    val brokeMidDown =
      prevCandle.close >= indicators.bbMiddleSeries.getOrElse(candles.lastIndex - 1) { bb.middle } &&
        lastCandle.close < bb.middle
    val holdingBelowMid = lastCandle.close < bb.middle && bb.percentB in 0.12..0.52
    val rejectedUpperBand =
      lastCandle.high >= bb.upper * 0.9995 && lastCandle.close < bb.upper && !lastCandle.isBullish

    val bbScoreBull =
      when {
        reclaimedMidUp || bouncedLowerBand -> 15
        holdingAboveMid -> 12
        lastCandle.close > bb.middle -> 7
        else -> 0
      }
    val bbScoreBear =
      when {
        brokeMidDown || rejectedUpperBand -> 15
        holdingBelowMid -> 12
        lastCandle.close < bb.middle -> 7
        else -> 0
      }

    // 4. Support / Resistance Proximity + Wick Rejection (Max 20)
    val srScoreBull =
      when {
        wickRejection.hasBullishLowerWick && wickRejection.nearSupportZone != null -> 20
        wickRejection.nearSupportZone != null && lastCandle.isBullish -> 12
        wickRejection.nearSupportZone != null -> 8
        else -> 0
      }
    val srScoreBear =
      when {
        wickRejection.hasBearishUpperWick && wickRejection.nearResistanceZone != null -> 20
        wickRejection.nearResistanceZone != null && !lastCandle.isBullish -> 12
        wickRejection.nearResistanceZone != null -> 8
        else -> 0
      }

    // 5. Candlestick Pattern Confirmation (Max 12)
    val patternScoreBull =
      when (pattern) {
        CandlestickPattern.HAMMER, CandlestickPattern.BULLISH_ENGULFING -> 12
        CandlestickPattern.BULLISH_MOMENTUM -> 10
        CandlestickPattern.NEUTRAL -> if (lastCandle.isBullish) 5 else 0
        else -> 0
      }
    val patternScoreBear =
      when (pattern) {
        CandlestickPattern.SHOOTING_STAR, CandlestickPattern.BEARISH_ENGULFING -> 12
        CandlestickPattern.BEARISH_MOMENTUM -> 10
        CandlestickPattern.NEUTRAL -> if (!lastCandle.isBullish) 5 else 0
        else -> 0
      }

    // 6. Volume Confirmation (Max 10)
    val volumeConfirmed = indicators.volumeRatio >= 1.15
    val volumeScore =
      when {
        indicators.volumeRatio >= 1.35 -> 10
        indicators.volumeRatio >= 1.15 -> 8
        indicators.volumeRatio >= 0.95 -> 4
        else -> 0
      }

    // 7. OCR & Vision Read Clarity (Max 8)
    val ocrPoints = (ocrReading.ocrClarityScore * 8.0).toInt().coerceIn(0, 8)
    val ocrClear = ocrReading.ocrClarityScore >= 0.55

    val bullTotalRaw =
      trendScoreBull + emaScoreBull + bbScoreBull + srScoreBull + patternScoreBull +
        (if (lastCandle.isBullish) volumeScore else 0) + ocrPoints
    val bearTotalRaw =
      trendScoreBear + emaScoreBear + bbScoreBear + srScoreBear + patternScoreBear +
        (if (!lastCandle.isBullish) volumeScore else 0) + ocrPoints

    val isBullCandidate = bullTotalRaw >= bearTotalRaw
    val dominantRaw = if (isBullCandidate) bullTotalRaw else bearTotalRaw
    val opposingRaw = if (isBullCandidate) bearTotalRaw else bullTotalRaw

    val isChoppyOrDoji =
      trend == TrendDirection.SIDEWAYS &&
        pattern == CandlestickPattern.DOJI_INDECISION
    val isSqueezeChop =
      bb.bandwidthRatio < 0.00055 &&
        abs(indicators.currentEma9 - indicators.currentEma21) < indicators.atr * 0.15
    val hasDirectionConflict = opposingRaw >= 40 && abs(bullTotalRaw - bearTotalRaw) < 22

    val cappedConfidence =
      when {
        !ocrClear -> minOf(dominantRaw, 60)
        isChoppyOrDoji || isSqueezeChop -> minOf(dominantRaw, 58)
        hasDirectionConflict -> minOf(dominantRaw, 62)
        else -> dominantRaw.coerceIn(0, 100)
      }

    val (windowAllowed, windowReason) =
      isWithinSignalWindowAndUnlocked(
        countdownRaw = ocrReading.candleCountdown,
        pairName = ocrReading.pairName,
        timeframeLabel = ocrReading.timeframeLabel,
      )

    val rawCandidateSignal =
      when {
        cappedConfidence < THRESHOLD_PERCENT -> SignalAction.WAIT
        isBullCandidate && (trendBullish || srScoreBull >= 12) && emaScoreBull >= 9 ->
          SignalAction.CALL
        !isBullCandidate && (trendBearish || srScoreBear >= 12) && emaScoreBear >= 9 ->
          SignalAction.PUT
        else -> SignalAction.WAIT
      }

    val finalSignal =
      if (windowAllowed) {
        rawCandidateSignal
      } else {
        SignalAction.WAIT
      }

    val rejectionZone =
      wickRejection.nearResistanceZone ?: wickRejection.nearSupportZone
    val rejectionTag =
      rejectionZone?.let {
        val decimals = if (currentPrice > 50.0) 3 else 5
        " | Rejection Zone: ${it.type.name} @ ${String.format("%.${decimals}f", it.price)}"
      } ?: ""

    val criteriaList =
      buildCriteriaList(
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
        patternScore = if (isBullCandidate) patternScoreBull else patternScoreBear,
        volumeRatio = indicators.volumeRatio,
        volumeScore =
          if (
            (isBullCandidate && lastCandle.isBullish) ||
              (!isBullCandidate && !lastCandle.isBullish)
          ) {
            volumeScore
          } else {
            0
          },
        volumeConfirmed = volumeConfirmed,
        ocrClarity = ocrReading.ocrClarityScore,
        ocrPoints = ocrPoints,
      )

    val summaryText =
      when (finalSignal) {
        SignalAction.CALL ->
          "CALL confirmed at $cappedConfidence% (>=65%): Bullish alignment & momentum$rejectionTag"
        SignalAction.PUT ->
          "PUT confirmed at $cappedConfidence% (>=65%): Bearish pressure & rejection$rejectionTag"
        SignalAction.WAIT ->
          when {
            !windowAllowed ->
              "WAIT ($cappedConfidence%): $windowReason$rejectionTag"
            !ocrClear ->
              "WAIT ($cappedConfidence%): OCR clarity too low (${(ocrReading.ocrClarityScore * 100).toInt()}%)$rejectionTag"
            isChoppyOrDoji || isSqueezeChop ->
              "WAIT ($cappedConfidence%): Choppy / sideways market — waiting for clear move$rejectionTag"
            hasDirectionConflict ->
              "WAIT ($cappedConfidence%): Conflicting signals — below 65% confirmation$rejectionTag"
            else ->
              "WAIT ($cappedConfidence%): Confirmation < 65% threshold$rejectionTag"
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

  private fun buildCriteriaList(...): List<CriterionEvaluation> { /* existing body */ }
}
