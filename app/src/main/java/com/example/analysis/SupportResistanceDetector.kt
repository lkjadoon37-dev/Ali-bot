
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
            return SupportResistanceSummary(
                null, null, null, null, emptyList()
            )
        }

        val validCandles = candles.filter {
            it.high.isFinite() &&
                it.low.isFinite() &&
                it.open.isFinite() &&
                it.close.isFinite() &&
                it.high >= it.low &&
                it.low > 0.0
        }

        if (validCandles.isEmpty()) {
            return SupportResistanceSummary(
                null, null, null, null, emptyList()
            )
        }

        val safePrice = currentPrice.takeIf {
            it.isFinite() && it > 0.0
        } ?: validCandles.last().close

        val safeAtr = atr.takeIf {
            it.isFinite() && it > 0.0
        } ?: abs(safePrice) * 0.0008

        val tolerance = (safeAtr * 0.85)
            .coerceAtLeast(abs(safePrice) * 0.0003)

        val pivots = mutableListOf<PivotPoint>()

        // 1. Detect swing highs and swing lows
        if (validCandles.size >= 5) {

            for (i in 2 until validCandles.size - 2) {

                val candle = validCandles[i]

                val isSwingHigh =
                    candle.high >= validCandles[i - 1].high &&
                        candle.high >= validCandles[i - 2].high &&
                        candle.high >= validCandles[i + 1].high &&
                        candle.high >= validCandles[i + 2].high

                val isSwingLow =
                    candle.low <= validCandles[i - 1].low &&
                        candle.low <= validCandles[i - 2].low &&
                        candle.low <= validCandles[i + 1].low &&
                        candle.low <= validCandles[i + 2].low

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

        } else if (validCandles.size >= 3) {

            for (i in 1 until validCandles.size - 1) {

                val candle = validCandles[i]

                if (
                    candle.high >= validCandles[i - 1].high &&
                    candle.high >= validCandles[i + 1].high
                ) {
                    pivots.add(
                        PivotPoint(
                            candle.high,
                            ZoneType.RESISTANCE,
                            1.0 + candle.upperWickRatio
                        )
                    )
                }

                if (
                    candle.low <= validCandles[i - 1].low &&
                    candle.low <= validCandles[i + 1].low
                ) {
                    pivots.add(
                        PivotPoint(
                            candle.low,
                            ZoneType.SUPPORT,
                            1.0 + candle.lowerWickRatio
                        )
                    )
                }
            }
        }

        // 2. Add session extremes
        val maxCandle = validCandles.maxBy { it.high }
        val minCandle = validCandles.minBy { it.low }

        val sortedLows = validCandles.map { it.low }.sorted()
        val sortedHighs = validCandles.map { it.high }.sortedDescending()

        val secondMinLow = sortedLows.getOrElse(1) {
            minCandle.low
        }

        val secondMaxHigh = sortedHighs.getOrElse(1) {
            maxCandle.high
        }

        pivots.add(
            PivotPoint(
                maxCandle.high,
                ZoneType.RESISTANCE,
                1.5 + maxCandle.upperWickRatio
            )
        )

        pivots.add(
            PivotPoint(
                secondMaxHigh,
                ZoneType.RESISTANCE,
                1.1
            )
        )

        pivots.add(
            PivotPoint(
                minCandle.low,
                ZoneType.SUPPORT,
                1.5 + minCandle.lowerWickRatio
            )
        )

        pivots.add(
            PivotPoint(
                secondMinLow,
                ZoneType.SUPPORT,
                1.1
            )
        )

        // 3. Cluster support and resistance separately
        val clusters = mutableListOf<MutableList<PivotPoint>>()

        for (pivot in pivots.sortedBy { it.price }) {

            val matchingCluster = clusters.firstOrNull { cluster ->

                val sameType =
                    cluster.first().type == pivot.type

                val averagePrice =
                    cluster.map { it.price }.average()

                sameType &&
                    abs(pivot.price - averagePrice) <= tolerance
            }

            if (matchingCluster != null) {
                matchingCluster.add(pivot)
            } else {
                clusters.add(mutableListOf(pivot))
            }
        }

        // 4. Calculate zone strength and actual candle touches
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

            val isStrong =
                touchCount >= 2 || reactionScore >= 2.2

            PriceZone(
                price = zonePrice,
                type = zoneType,
                strength = if (isStrong) {
                    ZoneStrength.STRONG
                } else {
                    ZoneStrength.IMMEDIATE
                },
                touchCount = touchCount.coerceAtLeast(1),
                rejectionScore = reactionScore.coerceAtLeast(1.0),
            )
        }

        // 5. Separate zones around current market price
        var supports = scoredZones
            .filter {
                it.type == ZoneType.SUPPORT &&
                    it.price <= safePrice
            }
            .sortedByDescending { it.price }

        var resistances = scoredZones
            .filter {
                it.type == ZoneType.RESISTANCE &&
                    it.price >= safePrice
            }
            .sortedBy { it.price }

        // 6. Create safe fallback zones when necessary
        if (supports.isEmpty()) {

            val fallbackPrice = minOf(
                minCandle.low,
                safePrice - safeAtr * 1.5
            )

            supports = listOf(
                PriceZone(
                    price = fallbackPrice,
                    type = ZoneType.SUPPORT,
                    strength = ZoneStrength.IMMEDIATE,
                    touchCount = 1,
                    rejectionScore = 1.0,
                )
            )
        }

        if (resistances.isEmpty()) {

            val fallbackPrice = maxOf(
                maxCandle.high,
                safePrice + safeAtr * 1.5
            )

            resistances = listOf(
                PriceZone(
                    price = fallbackPrice,
                    type = ZoneType.RESISTANCE,
                    strength = ZoneStrength.IMMEDIATE,
                    touchCount = 1,
                    rejectionScore = 1.0,
                )
            )
        }

        // 7. Select immediate and strong support
        val immediateSupport = supports.first().copy(
            strength = ZoneStrength.IMMEDIATE
        )

        val strongSupport = supports
            .filter {
                it.touchCount >= 2 ||
                    it.rejectionScore >= 1.8
            }
            .maxByOrNull {
                it.touchCount * 1.5 + it.rejectionScore
            }
            ?.copy(strength = ZoneStrength.STRONG)
            ?: supports.first().copy(
                strength = ZoneStrength.STRONG
            )

        // 8. Select immediate and strong resistance
        val immediateResistance = resistances.first().copy(
            strength = ZoneStrength.IMMEDIATE
        )

        val strongResistance = resistances
            .filter {
                it.touchCount >= 2 ||
                    it.rejectionScore >= 1.8
            }
            .maxByOrNull {
                it.touchCount * 1.5 + it.rejectionScore
            }
            ?.copy(strength = ZoneStrength.STRONG)
            ?: resistances.first().copy(
                strength = ZoneStrength.STRONG
            )

        // 9. Return all zones without merging opposite types
        val allZones = (
            scoredZones + supports + resistances
            )
            .distinctBy {
                it.type to it.price
            }
            .sortedBy { it.price }

        return SupportResistanceSummary(
            immediateSupport = immediateSupport,
            strongSupport = strongSupport,
            immediateResistance = immediateResistance,
            strongResistance = strongResistance,
            allZones = allZones,
        )
    }
}
