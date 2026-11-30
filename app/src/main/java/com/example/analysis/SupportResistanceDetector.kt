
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

        val validCandles = candles.filter {
            it.high.isFinite() &&
                it.low.isFinite() &&
                it.open.isFinite() &&
                it.close.isFinite() &&
                it.high >= it.low &&
                it.low > 0.0
        }

        if (validCandles.size < 5) {
            return emptySummary()
        }

        val safePrice = currentPrice.takeIf {
            it.isFinite() && it > 0.0
        } ?: validCandles.last().close

        val safeAtr = atr.takeIf {
            it.isFinite() && it > 0.0
        } ?: 0.0

        // Clustering tolerance is only used to group nearby real pivots.
        // It is never used to invent a price level.
        val tolerance = if (safeAtr > 0.0) {
            safeAtr * 0.35
        } else {
            abs(safePrice) * 0.0001
        }

        val pivots = mutableListOf<PivotPoint>()

        // Confirmed swing requires two candles on each side.
        for (i in 2 until validCandles.size - 2) {
            val candle = validCandles[i]

            val left1 = validCandles[i - 1]
            val left2 = validCandles[i - 2]
            val right1 = validCandles[i + 1]
            val right2 = validCandles[i + 2]

            val isSwingHigh =
                candle.high > left1.high &&
                    candle.high >= left2.high &&
                    candle.high > right1.high &&
                    candle.high >= right2.high

            val isSwingLow =
                candle.low < left1.low &&
                    candle.low <= left2.low &&
                    candle.low < right1.low &&
                    candle.low <= right2.low

            if (isSwingHigh) {
                pivots.add(
                    PivotPoint(
                        price = candle.high,
                        type = ZoneType.RESISTANCE,
                        rejectionStrength =
                            1.0 + candle.upperWickRatio * 2.0
                    )
                )
            }

            if (isSwingLow) {
                pivots.add(
                    PivotPoint(
                        price = candle.low,
                        type = ZoneType.SUPPORT,
                        rejectionStrength =
                            1.0 + candle.lowerWickRatio * 2.0
                    )
                )
            }
        }

        if (pivots.isEmpty()) {
            return emptySummary()
        }

        // Group only actual swing points of the same type.
        val clusters = mutableListOf<MutableList<PivotPoint>>()

        for (pivot in pivots.sortedBy { it.price }) {
            val matchingCluster = clusters.firstOrNull { cluster ->
                val sameType = cluster.first().type == pivot.type
                val averagePrice = cluster.map { it.price }.average()

                sameType &&
                    abs(pivot.price - averagePrice) <= tolerance
            }

            if (matchingCluster != null) {
                matchingCluster.add(pivot)
            } else {
                clusters.add(mutableListOf(pivot))
            }
        }

        val scoredZones = clusters.map { cluster ->
            val zoneType = cluster.first().type
            val zonePrice = cluster.map { it.price }.average()

            var touchCount = 0
            var reactionScore = 0.0

            for (candle in validCandles) {
                val touched = when (zoneType) {
                    ZoneType.SUPPORT ->
                        abs(candle.low - zonePrice) <= tolerance

                    ZoneType.RESISTANCE ->
                        abs(candle.high - zonePrice) <= tolerance
                }

                if (!touched) continue

                touchCount++

                when (zoneType) {
                    ZoneType.SUPPORT -> {
                        val bouncedUp =
                            candle.close >= zonePrice - tolerance * 0.25

                        reactionScore +=
                            (if (bouncedUp) 1.0 else 0.5) +
                                candle.lowerWickRatio * 1.5
                    }

                    ZoneType.RESISTANCE -> {
                        val rejectedDown =
                            candle.close <= zonePrice + tolerance * 0.25

                        reactionScore +=
                            (if (rejectedDown) 1.0 else 0.5) +
                                candle.upperWickRatio * 1.5
                    }
                }
            }

            if (touchCount == 0) {
                touchCount = cluster.size
                reactionScore = cluster.sumOf {
                    it.rejectionStrength
                }
            }

            val strong =
                touchCount >= 2 || reactionScore >= 2.2

            PriceZone(
                price = zonePrice,
                type = zoneType,
                strength = if (strong) {
                    ZoneStrength.STRONG
                } else {
                    ZoneStrength.IMMEDIATE
                },
                touchCount = touchCount,
                rejectionScore = reactionScore,
            )
        }

        // Only real swing levels on the correct side of market price.
        val supports = scoredZones
            .filter {
                it.type == ZoneType.SUPPORT &&
                    it.price <= safePrice
            }
            .sortedByDescending { it.price }

        val resistances = scoredZones
            .filter {
                it.type == ZoneType.RESISTANCE &&
                    it.price >= safePrice
            }
            .sortedBy { it.price }

        val immediateSupport = supports.firstOrNull()
            ?.copy(strength = ZoneStrength.IMMEDIATE)

        val immediateResistance = resistances.firstOrNull()
            ?.copy(strength = ZoneStrength.IMMEDIATE)

        val strongSupport = supports
            .filter {
                it.touchCount >= 2 ||
                    it.rejectionScore >= 2.2
            }
            .maxByOrNull {
                it.touchCount * 1.5 + it.rejectionScore
            }
            ?.copy(strength = ZoneStrength.STRONG)

        val strongResistance = resistances
            .filter {
                it.touchCount >= 2 ||
                    it.rejectionScore >= 2.2
            }
            .maxByOrNull {
                it.touchCount * 1.5 + it.rejectionScore
            }
            ?.copy(strength = ZoneStrength.STRONG)

        return SupportResistanceSummary(
            immediateSupport = immediateSupport,
            strongSupport = strongSupport,
            immediateResistance = immediateResistance,
            strongResistance = strongResistance,
            allZones = scoredZones.sortedBy { it.price },
        )
    }

    private fun emptySummary() = SupportResistanceSummary(
        immediateSupport = null,
        strongSupport = null,
        immediateResistance = null,
        strongResistance = null,
        allZones = emptyList(),
    )
}
