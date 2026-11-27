package com.example.analysis

import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.PriceZone
import com.example.model.SupportResistanceSummary
import com.example.model.TrendDirection
import com.example.model.WickRejection
import kotlin.math.abs

object PriceActionAnalyzer {

  fun detectPattern(candles: List<Candle>): CandlestickPattern {
    if (candles.isEmpty()) return CandlestickPattern.NEUTRAL
    val cur = candles.last()
    val prev = if (candles.size >= 2) candles[candles.size - 2] else null

    // Check Doji / indecision first
    if (cur.bodyRatio <= 0.14 && cur.lowerWickRatio < 0.55 && cur.upperWickRatio < 0.55) {
      return CandlestickPattern.DOJI_INDECISION
    }

    // Bullish Engulfing
    if (
      prev != null &&
        !prev.isBullish &&
        cur.isBullish &&
        cur.open <= prev.close + prev.bodySize * 0.15 &&
        cur.close >= prev.open &&
        cur.bodySize > prev.bodySize * 1.05
    ) {
      return CandlestickPattern.BULLISH_ENGULFING
    }

    // Bearish Engulfing
    if (
      prev != null &&
        prev.isBullish &&
        !cur.isBullish &&
        cur.open >= prev.close - prev.bodySize * 0.15 &&
        cur.close <= prev.open &&
        cur.bodySize > prev.bodySize * 1.05
    ) {
      return CandlestickPattern.BEARISH_ENGULFING
    }

    // Hammer / Bullish Pin Bar (long lower wick, small upper wick, body in upper third)
    if (cur.lowerWickRatio >= 0.50 && cur.upperWickRatio <= 0.22 && cur.lowerWick >= cur.bodySize * 1.6) {
      return CandlestickPattern.HAMMER
    }

    // Shooting Star / Bearish Pin Bar (long upper wick, small lower wick, body in lower third)
    if (cur.upperWickRatio >= 0.50 && cur.lowerWickRatio <= 0.22 && cur.upperWick >= cur.bodySize * 1.6) {
      return CandlestickPattern.SHOOTING_STAR
    }

    // Strong momentum candles
    if (cur.isBullish && cur.bodyRatio >= 0.62 && cur.upperWickRatio <= 0.18) {
      return CandlestickPattern.BULLISH_MOMENTUM
    }
    if (!cur.isBullish && cur.bodyRatio >= 0.62 && cur.lowerWickRatio <= 0.18) {
      return CandlestickPattern.BEARISH_MOMENTUM
    }

    return CandlestickPattern.NEUTRAL
  }

  fun analyzeWickRejection(
    candles: List<Candle>,
    srSummary: SupportResistanceSummary,
    atr: Double,
  ): WickRejection {
    val cur = candles.last()
    val prev = if (candles.size >= 2) candles[candles.size - 2] else cur
    val proximityTolerance = (atr * 0.90).coerceAtLeast(abs(cur.close) * 0.00035)

    // Evaluate wick on current OR immediately preceding trigger candle
    val bestLowerRatio = maxOf(cur.lowerWickRatio, prev.lowerWickRatio)
    val bestUpperRatio = maxOf(cur.upperWickRatio, prev.upperWickRatio)

    val supportCandidates =
      listOfNotNull(srSummary.immediateSupport, srSummary.strongSupport)
    val resistanceCandidates =
      listOfNotNull(srSummary.immediateResistance, srSummary.strongResistance)

    val nearSupport: PriceZone? =
      supportCandidates.minByOrNull { abs(cur.low - it.price) }?.takeIf { zone ->
        abs(cur.low - zone.price) <= proximityTolerance ||
          abs(prev.low - zone.price) <= proximityTolerance ||
          (cur.low <= zone.price && cur.close >= zone.price)
      }

    val nearResistance: PriceZone? =
      resistanceCandidates.minByOrNull { abs(cur.high - it.price) }?.takeIf { zone ->
        abs(cur.high - zone.price) <= proximityTolerance ||
          abs(prev.high - zone.price) <= proximityTolerance ||
          (cur.high >= zone.price && cur.close <= zone.price)
      }

    // Strict rejection: meaningful lower wick (>= 38%) near support AND closing bullish or recovering
    val bullishLowerWick =
      bestLowerRatio >= 0.38 &&
        nearSupport != null &&
        cur.close >= cur.open - cur.totalRange * 0.12

    // Strict rejection: meaningful upper wick (>= 38%) near resistance AND closing bearish or fading
    val bearishUpperWick =
      bestUpperRatio >= 0.38 &&
        nearResistance != null &&
        cur.close <= cur.open + cur.totalRange * 0.12

    val status =
      when {
        bullishLowerWick && nearSupport != null ->
          "Bullish lower-wick rejection at ${nearSupport.strength.label} Support (${(bestLowerRatio * 100).toInt()}%)"
        bearishUpperWick && nearResistance != null ->
          "Bearish upper-wick rejection at ${nearResistance.strength.label} Resistance (${(bestUpperRatio * 100).toInt()}%)"
        bestLowerRatio >= 0.42 ->
          "Mid-range lower wick (${(bestLowerRatio * 100).toInt()}%) — awaiting S/R touch"
        bestUpperRatio >= 0.42 ->
          "Mid-range upper wick (${(bestUpperRatio * 100).toInt()}%) — awaiting S/R touch"
        else -> "No decisive wick rejection at S/R"
      }

    return WickRejection(
      hasBullishLowerWick = bullishLowerWick,
      hasBearishUpperWick = bearishUpperWick,
      lowerWickRatio = bestLowerRatio,
      upperWickRatio = bestUpperRatio,
      nearSupportZone = nearSupport,
      nearResistanceZone = nearResistance,
      statusSummary = status,
    )
  }

  fun detectTrend(
    candles: List<Candle>,
    ema9: Double,
    prevEma9: Double,
    ema21: Double,
    prevEma21: Double,
    atr: Double,
  ): TrendDirection {
    if (candles.size < 4) return TrendDirection.SIDEWAYS

    val emaSlope21 = ema21 - prevEma21
    val emaSpread = ema9 - ema21
    val minDirectionalSlope = atr * 0.035

    val recent = candles.takeLast(6)
    val netMove = recent.last().close - recent.first().open
    val isChoppy = abs(netMove) < atr * 0.45 && abs(emaSpread) < atr * 0.18

    if (isChoppy) return TrendDirection.SIDEWAYS

    return when {
      ema9 > ema21 && emaSlope21 > minDirectionalSlope && recent.last().close >= ema21 ->
        TrendDirection.BULLISH
      ema9 < ema21 && emaSlope21 < -minDirectionalSlope && recent.last().close <= ema21 ->
        TrendDirection.BEARISH
      emaSpread > atr * 0.15 && ema9 > prevEma9 -> TrendDirection.BULLISH
      emaSpread < -atr * 0.15 && ema9 < prevEma9 -> TrendDirection.BEARISH
      else -> TrendDirection.SIDEWAYS
    }
  }
}
