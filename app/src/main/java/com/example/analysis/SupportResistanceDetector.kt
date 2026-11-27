package com.example.analysis

import com.example.model.Candle
import com.example.model.PriceZone
import com.example.model.SupportResistanceSummary
import com.example.model.ZoneStrength
import com.example.model.ZoneType
import kotlin.math.abs

object SupportResistanceDetector {

  private data class PivotPoint(
    val price: Double,
    val type: ZoneType,
    val rejectionStrength: Double,
  )

  fun detectZones(
    candles: List<Candle>,
    currentPrice: Double,
    atr: Double,
  ): SupportResistanceSummary {
    if (candles.isEmpty()) {
      return SupportResistanceSummary(null, null, null, null, emptyList())
    }

    val safePrice = if (currentPrice > 0.0) currentPrice else candles.last().close
    val safeAtr = if (atr > 0.0) atr else abs(safePrice) * 0.0008
    val tolerance = (safeAtr * 0.85).coerceAtLeast(abs(safePrice) * 0.0003)
    val pivots = mutableListOf<PivotPoint>()

    // 1. Extract swing highs/lows when enough candles exist
    if (candles.size >= 5) {
      for (i in 2 until candles.size - 2) {
        val c = candles[i]
        val isSwingHigh =
          c.high >= candles[i - 1].high &&
            c.high >= candles[i - 2].high &&
            c.high >= candles[i + 1].high &&
            c.high >= candles[i + 2].high
        val isSwingLow =
          c.low <= candles[i - 1].low &&
            c.low <= candles[i - 2].low &&
            c.low <= candles[i + 1].low &&
            c.low <= candles[i + 2].low

        if (isSwingHigh) {
          pivots.add(
            PivotPoint(
              price = c.high,
              type = ZoneType.RESISTANCE,
              rejectionStrength = 1.0 + c.upperWickRatio * 2.0,
            )
          )
        }
        if (isSwingLow) {
          pivots.add(
            PivotPoint(
              price = c.low,
              type = ZoneType.SUPPORT,
              rejectionStrength = 1.0 + c.lowerWickRatio * 2.0,
            )
          )
        }
      }
    } else if (candles.size >= 3) {
      for (i in 1 until candles.size - 1) {
        val c = candles[i]
        if (c.high >= candles[i - 1].high && c.high >= candles[i + 1].high) {
          pivots.add(PivotPoint(c.high, ZoneType.RESISTANCE, 1.0 + c.upperWickRatio))
        }
        if (c.low <= candles[i - 1].low && c.low <= candles[i + 1].low) {
          pivots.add(PivotPoint(c.low, ZoneType.SUPPORT, 1.0 + c.lowerWickRatio))
        }
      }
    }

    // Include session high/low and lowest/highest candle lows so support & resistance stay anchored
    val maxCandle = candles.maxByOrNull { it.high }!!
    val minCandle = candles.minByOrNull { it.low }!!
    val secondMinLow =
      candles.map { it.low }.sorted().getOrElse(1) { minCandle.low }
    val secondMaxHigh =
      candles.map { it.high }.sortedDescending().getOrElse(1) { maxCandle.high }

    pivots.add(PivotPoint(maxCandle.high, ZoneType.RESISTANCE, 1.5 + maxCandle.upperWickRatio))
    pivots.add(PivotPoint(secondMaxHigh, ZoneType.RESISTANCE, 1.1))
    pivots.add(PivotPoint(minCandle.low, ZoneType.SUPPORT, 1.5 + minCandle.lowerWickRatio))
    pivots.add(PivotPoint(secondMinLow, ZoneType.SUPPORT, 1.1))

    // 2. Cluster nearby pivot prices into price zones
    val clusters = mutableListOf<MutableList<PivotPoint>>()
    for (pivot in pivots.sortedBy { it.price }) {
      val matchingCluster =
        clusters.firstOrNull { cluster ->
          val avg = cluster.map { it.price }.average()
          abs(pivot.price - avg) <= tolerance
        }
      if (matchingCluster != null) {
        matchingCluster.add(pivot)
      } else {
        clusters.add(mutableListOf(pivot))
      }
    }

    // 3. Score zones and assign support/resistance relative to current price
    val scoredZones =
      clusters.map { cluster ->
        val zonePrice = cluster.map { it.price }.average()
        val zoneType =
          if (zonePrice <= safePrice) ZoneType.SUPPORT else ZoneType.RESISTANCE

        var touchCount = 0
        var reactionScore = 0.0
        for (candle in candles) {
          val touchedSupport =
            zoneType == ZoneType.SUPPORT &&
              abs(candle.low - zonePrice) <= tolerance
          val touchedResistance =
            zoneType == ZoneType.RESISTANCE &&
              abs(candle.high - zonePrice) <= tolerance

          if (touchedSupport) {
            touchCount++
            val bouncedUp = candle.close >= zonePrice - tolerance * 0.25
            reactionScore += (if (bouncedUp) 1.0 else 0.5) + candle.lowerWickRatio * 1.5
          } else if (touchedResistance) {
            touchCount++
            val rejectedDown = candle.close <= zonePrice + tolerance * 0.25
            reactionScore += (if (rejectedDown) 1.0 else 0.5) + candle.upperWickRatio * 1.5
          }
        }

        if (touchCount == 0) {
          touchCount = cluster.size
          reactionScore = cluster.sumOf { it.rejectionStrength }
        }

        val isStrong = touchCount >= 2 || reactionScore >= 2.2
        PriceZone(
          price = zonePrice,
          type = zoneType,
          strength = if (isStrong) ZoneStrength.STRONG else ZoneStrength.IMMEDIATE,
          touchCount = touchCount.coerceAtLeast(1),
          rejectionScore = reactionScore.coerceAtLeast(1.0),
        )
      }

    var supports =
      scoredZones.filter { it.type == ZoneType.SUPPORT }.sortedByDescending { it.price }
    var resistances =
      scoredZones.filter { it.type == ZoneType.RESISTANCE }.sortedBy { it.price }

    // Fallback support if all clustered zones ended up above safePrice
    if (supports.isEmpty()) {
      val fallbackSupPrice = minOf(minCandle.low, safePrice - safeAtr * 1.5)
      val fallbackSup =
        PriceZone(
          price = fallbackSupPrice,
          type = ZoneType.SUPPORT,
          strength = ZoneStrength.IMMEDIATE,
          touchCount = 1,
          rejectionScore = 1.0,
        )
      supports = listOf(fallbackSup)
    }

    // Fallback resistance if all clustered zones ended up below safePrice
    if (resistances.isEmpty()) {
      val fallbackResPrice = maxOf(maxCandle.high, safePrice + safeAtr * 1.5)
      val fallbackRes =
        PriceZone(
          price = fallbackResPrice,
          type = ZoneType.RESISTANCE,
          strength = ZoneStrength.IMMEDIATE,
          touchCount = 1,
          rejectionScore = 1.0,
        )
      resistances = listOf(fallbackRes)
    }

    val immediateSupport = supports.first().copy(strength = ZoneStrength.IMMEDIATE)
    val strongSupport =
      supports
        .filter { it.touchCount >= 2 || it.rejectionScore >= 1.8 }
        .maxByOrNull { it.touchCount * 1.5 + it.rejectionScore }
        ?.copy(strength = ZoneStrength.STRONG)
        ?: supports.last().copy(strength = ZoneStrength.STRONG)

    val immediateResistance = resistances.first().copy(strength = ZoneStrength.IMMEDIATE)
    val strongResistance =
      resistances
        .filter { it.touchCount >= 2 || it.rejectionScore >= 1.8 }
        .maxByOrNull { it.touchCount * 1.5 + it.rejectionScore }
        ?.copy(strength = ZoneStrength.STRONG)
        ?: resistances.last().copy(strength = ZoneStrength.STRONG)

    val allWithFallbacks = (scoredZones + supports + resistances).distinctBy { it.price }

    return SupportResistanceSummary(
      immediateSupport = immediateSupport,
      strongSupport = strongSupport,
      immediateResistance = immediateResistance,
      strongResistance = strongResistance,
      allZones = allWithFallbacks.sortedBy { it.price },
    )
  }
}
