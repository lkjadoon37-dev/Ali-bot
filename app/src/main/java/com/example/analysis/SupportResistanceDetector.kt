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
    if (candles.size < 5) {
      return SupportResistanceSummary(null, null, null, null, emptyList())
    }

    val tolerance = (atr * 0.65).coerceAtLeast(abs(currentPrice) * 0.00025)
    val pivots = mutableListOf<PivotPoint>()

    // 1. Extract local swing highs and swing lows (fractal lookback = 2, plus edge swing check)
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

    // Also include extreme session high/low and recent significant wicks so we always anchor key bounds
    val maxCandle = candles.maxByOrNull { it.high }!!
    val minCandle = candles.minByOrNull { it.low }!!
    pivots.add(PivotPoint(maxCandle.high, ZoneType.RESISTANCE, 1.5 + maxCandle.upperWickRatio))
    pivots.add(PivotPoint(minCandle.low, ZoneType.SUPPORT, 1.5 + minCandle.lowerWickRatio))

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

    // 3. Count historical touches + wick reactions for each cluster
    val scoredZones =
      clusters.mapNotNull { cluster ->
        val zonePrice = cluster.map { it.price }.average()
        val zoneType =
          if (zonePrice <= currentPrice) ZoneType.SUPPORT else ZoneType.RESISTANCE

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
            val bouncedUp = candle.close > zonePrice
            reactionScore += (if (bouncedUp) 1.0 else 0.4) + candle.lowerWickRatio * 1.5
          } else if (touchedResistance) {
            touchCount++
            val rejectedDown = candle.close < zonePrice
            reactionScore += (if (rejectedDown) 1.0 else 0.4) + candle.upperWickRatio * 1.5
          }
        }

        if (touchCount == 0) {
          touchCount = cluster.size
          reactionScore = cluster.sumOf { it.rejectionStrength }
        }

        val isStrong = touchCount >= 2 || reactionScore >= 2.6
        PriceZone(
          price = zonePrice,
          type = zoneType,
          strength = if (isStrong) ZoneStrength.STRONG else ZoneStrength.IMMEDIATE,
          touchCount = touchCount,
          rejectionScore = reactionScore,
        )
      }

    val supports = scoredZones.filter { it.type == ZoneType.SUPPORT }.sortedByDescending { it.price }
    val resistances = scoredZones.filter { it.type == ZoneType.RESISTANCE }.sortedBy { it.price }

    val immediateSupport = supports.firstOrNull()?.copy(strength = ZoneStrength.IMMEDIATE)
    val strongSupport =
      supports
        .filter { it.touchCount >= 2 || it.rejectionScore >= 2.2 }
        .maxByOrNull { it.touchCount * 1.5 + it.rejectionScore }
        ?.copy(strength = ZoneStrength.STRONG)
        ?: supports.maxByOrNull { it.rejectionScore }?.copy(strength = ZoneStrength.STRONG)

    val immediateResistance = resistances.firstOrNull()?.copy(strength = ZoneStrength.IMMEDIATE)
    val strongResistance =
      resistances
        .filter { it.touchCount >= 2 || it.rejectionScore >= 2.2 }
        .maxByOrNull { it.touchCount * 1.5 + it.rejectionScore }
        ?.copy(strength = ZoneStrength.STRONG)
        ?: resistances.maxByOrNull { it.rejectionScore }?.copy(strength = ZoneStrength.STRONG)

    return SupportResistanceSummary(
      immediateSupport = immediateSupport,
      strongSupport = strongSupport,
      immediateResistance = immediateResistance,
      strongResistance = strongResistance,
      allZones = scoredZones.sortedBy { it.price },
    )
  }
}
