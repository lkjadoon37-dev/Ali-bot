package com.example.analysis

import com.example.model.Candle
import com.example.model.PriceZone
import com.example.model.SupportResistanceSummary
import com.example.model.ZoneStrength
import com.example.model.ZoneType
import kotlin.math.abs

/**
 * Detects S/R only from confirmed swing pivots that produce a meaningful
 * directional move. A candle merely touching a price in the middle of a
 * range can never create a zone.
 */
object SupportResistanceDetector {

    private data class Swing(
        val price: Double,
        val type: ZoneType,
        val pivotIndex: Int,
        val reactionDistance: Double,
        val wickRatio: Double,
    )

    private data class Candidate(
        val price: Double,
        val type: ZoneType,
        val pivotCount: Int,
        val retestCount: Int,
        val reactionDistance: Double,
        val rejectionScore: Double,
    )

    fun detectZones(
        candles: List<Candle>,
        currentPrice: Double,
        atr: Double,
    ): SupportResistanceSummary {
        val valid = candles.filter {
            it.open.isFinite() && it.high.isFinite() &&
                it.low.isFinite() && it.close.isFinite() &&
                it.low > 0.0 && it.high >= maxOf(it.open, it.close) &&
                it.low <= minOf(it.open, it.close) && it.high > it.low
        }
        if (valid.size < 7) return emptySummary()

        val marketPrice = currentPrice.takeIf { it.isFinite() && it > 0.0 }
            ?: valid.last().close
        val safeAtr = atr.takeIf { it.isFinite() && it > 0.0 }
            ?: valid.map { it.high - it.low }.average().takeIf { it.isFinite() && it > 0.0 }
            ?: marketPrice * 0.0001

        // Tolerance groups nearby genuine pivots; it never creates a level.
        val tolerance = maxOf(safeAtr * 0.22, marketPrice * 0.00001)
        val minimumReaction = maxOf(safeAtr * 0.85, marketPrice * 0.00008)

        val swings = mutableListOf<Swing>()

        // Two candles on both sides confirm that the pivot is a real swing.
        for (i in 2 until valid.size - 2) {
            val pivot = valid[i]
            val left = valid.subList(i - 2, i)
            val right = valid.subList(i + 1, i + 3)

            val swingHigh = pivot.high > left.maxOf { it.high } &&
                pivot.high > right.maxOf { it.high }
            val swingLow = pivot.low < left.minOf { it.low } &&
                pivot.low < right.minOf { it.low }

            if (!swingHigh && !swingLow) continue

            // Confirm direction by requiring price to move away from the pivot.
            // The next three closes are used; a mere wick touch is insufficient.
            val reactionEnd = minOf(valid.lastIndex, i + 3)
            val reactionCandles = valid.subList(i + 1, reactionEnd + 1)
            if (reactionCandles.isEmpty()) continue

            if (swingLow) {
                val rise = reactionCandles.maxOf { it.close } - pivot.low
                if (rise >= minimumReaction) {
                    swings += Swing(
                        pivot.low, ZoneType.SUPPORT, i, rise, pivot.lowerWickRatio
                    )
                }
            }

            if (swingHigh) {
                val fall = pivot.high - reactionCandles.minOf { it.close }
                if (fall >= minimumReaction) {
                    swings += Swing(
                        pivot.high, ZoneType.RESISTANCE, i, fall, pivot.upperWickRatio
                    )
                }
            }
        }

        if (swings.isEmpty()) return emptySummary()

        val candidates = mutableListOf<Candidate>()
        for (type in ZoneType.entries) {
            val typed = swings.filter { it.type == type }.sortedBy { it.price }
            val clusters = mutableListOf<MutableList<Swing>>()

            for (swing in typed) {
                val cluster = clusters.firstOrNull {
                    abs(swing.price - it.map(Swing::price).average()) <= tolerance
                }
                if (cluster == null) clusters += mutableListOf(swing)
                else cluster += swing
            }

            for (cluster in clusters) {
                val level = cluster.map { it.price }.average()
                val strongestReaction = cluster.maxOf { it.reactionDistance }
                val strongestWick = cluster.maxOf { it.wickRatio }

                // Ignore weak pivots: require a strong move away, a clear wick
                // rejection plus a meaningful move, or repeated confirmed swings.
                val qualityConfirmed =
                    strongestReaction >= safeAtr * 1.15 ||
                    (strongestWick >= 0.45 && strongestReaction >= safeAtr * 0.85) ||
                    cluster.size >= 2
                if (!qualityConfirmed) continue

                val lastPivotIndex = cluster.maxOf { it.pivotIndex }
                val laterCandles = valid.drop(lastPivotIndex + 3)
                val broken = when (type) {
                    ZoneType.SUPPORT -> laterCandles.any {
                        it.close < level - tolerance
                    }
                    ZoneType.RESISTANCE -> laterCandles.any {
                        it.close > level + tolerance
                    }
                }
                if (broken) continue

                // Count separate directional retests only; repeated adjacent
                // candles in the same touch do not inflate strength.
                var retests = 0
                var wasTouching = false
                for (candle in laterCandles) {
                    val touching = when (type) {
                        ZoneType.SUPPORT ->
                            candle.low <= level + tolerance &&
                                candle.low >= level - tolerance * 1.5 &&
                                candle.close >= level + minimumReaction * 0.15
                        ZoneType.RESISTANCE ->
                            candle.high >= level - tolerance &&
                                candle.high <= level + tolerance * 1.5 &&
                                candle.close <= level - minimumReaction * 0.15
                    }
                    if (touching && !wasTouching) retests++
                    wasTouching = touching
                }

                candidates += Candidate(
                    price = level,
                    type = type,
                    pivotCount = cluster.size,
                    retestCount = retests,
                    reactionDistance = strongestReaction,
                    rejectionScore = strongestWick * 2.0 +
                        strongestReaction / safeAtr + retests * 0.5,
                )
            }
        }

        val zones = candidates.map { candidate ->
            val repeated = candidate.pivotCount >= 2 || candidate.retestCount >= 2
            PriceZone(
                price = candidate.price,
                type = candidate.type,
                strength = if (repeated) ZoneStrength.STRONG else ZoneStrength.IMMEDIATE,
                touchCount = candidate.pivotCount + candidate.retestCount,
                rejectionScore = candidate.rejectionScore,
            )
        }

        val supports = zones.filter {
            it.type == ZoneType.SUPPORT && it.price < marketPrice
        }.sortedByDescending { it.price }

        val resistances = zones.filter {
            it.type == ZoneType.RESISTANCE && it.price > marketPrice
        }.sortedBy { it.price }

        val immediateSupport = supports.firstOrNull()
        val immediateResistance = resistances.firstOrNull()
        val strongSupport = supports.filter {
            it.strength == ZoneStrength.STRONG
        }.maxByOrNull { it.touchCount * 2.0 + it.rejectionScore }
        val strongResistance = resistances.filter {
            it.strength == ZoneStrength.STRONG
        }.maxByOrNull { it.touchCount * 2.0 + it.rejectionScore }

        return SupportResistanceSummary(
            immediateSupport = immediateSupport,
            strongSupport = strongSupport,
            immediateResistance = immediateResistance,
            strongResistance = strongResistance,
            allZones = zones.sortedBy { it.price },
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
