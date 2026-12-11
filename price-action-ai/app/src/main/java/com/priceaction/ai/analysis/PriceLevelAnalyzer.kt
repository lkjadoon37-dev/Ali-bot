package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Selective closed-candle support/resistance detector.
 *
 * A level is accepted only when it has distinct price reactions, not merely
 * several adjacent candles. Two consecutive closes beyond the zone confirm
 * a break and reverse the zone's role.
 */
class PriceLevelAnalyzer(
    private val lookback: Int = 120,
    private val toleranceRangeFactor: Double = 0.22,
    private val minimumTouches: Int = 2,
    private val maximumLevelsPerSide: Int = 4
) {
    private data class Reaction(
        val index: Int,
        val price: Double,
        val weight: Int,
        val rejection: Boolean,
        val zoneLower: Double,
        val zoneUpper: Double
    )

    private enum class LevelRole { SUPPORT, RESISTANCE }

    private data class Zone(
        val price: Double,
        val touches: Int,
        val rejections: Int,
        val strength: Int,
        val lower: Double,
        val upper: Double,
        val rank: Double,
        val role: LevelRole,
        val brokeDownNow: Boolean,
        val brokeUpNow: Boolean
    )

    fun analyze(input: List<Candle>): PriceLevelSnapshot {
        val candles = input.takeLast(lookback)
        if (candles.size < 10) return PriceLevelSnapshot()

        val current = candles.last()
        val recentRanges = candles.takeLast(20).map { it.range }.sorted()
        val averageRange = recentRanges[recentRanges.size / 2].coerceAtLeast(1e-9)
        val tolerance = max(averageRange * toleranceRangeFactor, abs(current.close) * 0.00001)
        val lows = mutableListOf<Reaction>()
        val highs = mutableListOf<Reaction>()

        // Use confirmed local pivots and candle rejection; ignore the unfinished
        // edge candles so a moving candle cannot manufacture a new level.
        for (i in 2 until candles.lastIndex - 2) {
            val c = candles[i]
            val lowerRatio = c.lowerWick / c.range
            val upperRatio = c.upperWick / c.range

            val bullReject = lowerRatio >= 0.38 &&
                c.closeLocation >= 0.62 &&
                c.lowerWick >= max(c.body * 0.85, c.range * 0.20)
            val bearReject = upperRatio >= 0.38 &&
                c.closeLocation <= 0.38 &&
                c.upperWick >= max(c.body * 0.85, c.range * 0.20)

            val swingHigh = c.high >= candles[i - 2].high &&
                c.high >= candles[i - 1].high &&
                c.high > candles[i + 1].high &&
                c.high > candles[i + 2].high
            val swingLow = c.low <= candles[i - 2].low &&
                c.low <= candles[i - 1].low &&
                c.low < candles[i + 1].low &&
                c.low < candles[i + 2].low

            if (swingHigh) {
                val weight = when {
                    bearReject && swingHigh -> 4
                    bearReject -> 3
                    else -> 2
                }
                highs += Reaction(
                    i, c.high, weight, bearReject,
                    max(c.open, c.close), c.high
                )
            }

            if (swingLow) {
                val weight = when {
                    bullReject && swingLow -> 4
                    bullReject -> 3
                    else -> 2
                }
                lows += Reaction(
                    i, c.low, weight, bullReject,
                    c.low, min(c.open, c.close)
                )
            }
        }

        // Do not promote the first/last chart candle to a swing extreme:
        // an edge candle has not received the required two closed bars of confirmation.

        fun buildZones(points: List<Reaction>, originalRole: LevelRole): List<Zone> {
            val clusters = mutableListOf<MutableList<Reaction>>()
            for (point in points.sortedBy { it.price }) {
                val group = clusters.lastOrNull()
                val center = group?.let { g ->
                    g.sumOf { it.price * it.weight } /
                        g.sumOf { it.weight }.coerceAtLeast(1)
                }
                if (group != null && center != null &&
                    abs(point.price - center) <= tolerance
                ) {
                    group += point
                } else {
                    clusters += mutableListOf(point)
                }
            }

            return clusters.mapNotNull { group ->
                // A cluster gets one vote per distinct reaction. Repeated pivots
                // only one or two candles apart are not independent retests.
                val unique = mutableListOf<Reaction>()
                for (reaction in group.sortedBy { it.index }) {
                    val previous = unique.lastOrNull()
                    if (previous == null || reaction.index - previous.index >= 3) {
                        unique += reaction
                    } else if (reaction.weight > previous.weight) {
                        unique[unique.lastIndex] = reaction
                    }
                }
                if (unique.size < minimumTouches) return@mapNotNull null

                val weightSum = unique.sumOf { it.weight }.coerceAtLeast(1)
                val center = unique.sumOf { it.price * it.weight } / weightSum

                val rawLower = unique.sumOf { it.zoneLower * it.weight } / weightSum
                val rawUpper = unique.sumOf { it.zoneUpper * it.weight } / weightSum
                val maxWidth = averageRange * 0.65
                var lower = max(rawLower, center - maxWidth)
                var upper = min(rawUpper, center + maxWidth)

                if (upper <= lower || upper - lower < tolerance * 0.35) {
                    if (originalRole == LevelRole.SUPPORT) {
                        lower = center - tolerance * 0.10
                        upper = center + tolerance * 0.45
                    } else {
                        lower = center - tolerance * 0.45
                        upper = center + tolerance * 0.10
                    }
                }

                // Count only reactions followed by a meaningful move away from
                // the level within the next four candles.
                val effectiveRejections = unique.count { reaction ->
                    val end = min(candles.lastIndex, reaction.index + 4)
                    if (reaction.index >= end) {
                        false
                    } else if (originalRole == LevelRole.SUPPORT) {
                        (reaction.index + 1..end).any {
                            candles[it].close - reaction.price >= averageRange * 0.55
                        }
                    } else {
                        (reaction.index + 1..end).any {
                            reaction.price - candles[it].close >= averageRange * 0.55
                        }
                    }
                }

                // A single confirmed swing wick preserves an absolute chart extreme.
                // Multi-touch zones need at least half of their independent reactions
                // to produce a meaningful move away; requiring every touch to reject
                // discarded otherwise useful levels after one weak/neutral retest.
                val requiredRejections = (unique.size + 1) / 2
                if (unique.size > 1 && effectiveRejections < requiredRejections) {
                    return@mapNotNull null
                }

                // A confirmed break is permanent for this detected zone.
                // Check every pair of CLOSED candles after its first confirmed
                // reaction, not only the latest two: a later price recovery must
                // never reactivate an already-broken support/resistance level.
                val firstReactionIndex = unique.minOf { it.index }
                fun hasTwoConsecutiveClosesBeyond(boundary: Double, below: Boolean): Boolean {
                    for (index in firstReactionIndex + 1 until candles.lastIndex) {
                        val firstClose = candles[index].close
                        val secondClose = candles[index + 1].close
                        val firstBeyond = if (below) firstClose < boundary else firstClose > boundary
                        val secondBeyond = if (below) secondClose < boundary else secondClose > boundary
                        if (firstBeyond && secondBeyond) return true
                    }
                    return false
                }
                val brokeDown = originalRole == LevelRole.SUPPORT &&
                    hasTwoConsecutiveClosesBeyond(lower - tolerance * 0.15, below = true)
                val brokeUp = originalRole == LevelRole.RESISTANCE &&
                    hasTwoConsecutiveClosesBeyond(upper + tolerance * 0.15, below = false)

                // A confirmed break removes the old level; do not relabel it
                // as the opposite side on this same chart snapshot.
                val role = originalRole

                val recency = unique.maxOf { it.index }.toDouble() /
                    (candles.size - 1).coerceAtLeast(1)
                // Two independent tests are a developing zone, not automatically
                // a strong one. Three spaced reactions plus actual rejection are needed
                // before the score can enter the strong range.
                val touchScore = (unique.size * 8).coerceAtMost(32)
                val rejectionScore = (effectiveRejections * 10).coerceAtMost(30)
                val spacingScore = when { unique.size >= 3 -> 12; unique.size == 2 -> 6; else -> 4 }
                val recencyScore = (recency * 16).toInt()
                val strength = (touchScore + rejectionScore +
                    spacingScore + recencyScore).coerceIn(0, 100)

                // A level with no proven rejection is not promoted as strong.
                if (strength < 24) return@mapNotNull null

                val distanceScore = 100.0 /
                    (1.0 + abs(current.close - center) / (averageRange * 2.0))
                val rank = strength * 0.72 + distanceScore * 0.28

                Zone(
                    center, unique.size, effectiveRejections, strength,
                    lower, upper, rank, role, brokeDown, brokeUp
                )
            }
        }

        val all = buildZones(lows, LevelRole.SUPPORT) +
            buildZones(highs, LevelRole.RESISTANCE)

        // Suppress duplicate bands, but do not let one level erase another
        // genuinely separate reaction zone.
        val minimumLevelGap = averageRange * 0.70
        val separated = mutableListOf<Zone>()
        for (candidate in all.sortedByDescending { it.rank }) {
            if (separated.none { abs(candidate.price - it.price) < minimumLevelGap }) {
                separated += candidate
            }
        }

        val supportCandidates = separated
            .filter { it.role == LevelRole.SUPPORT && !it.brokeDownNow && it.price <= current.close + tolerance }
            .sortedByDescending { it.price }
        val resistanceCandidates = separated
            .filter { it.role == LevelRole.RESISTANCE && !it.brokeUpNow && it.price >= current.close - tolerance }
            .sortedBy { it.price }

        // Retain nearest levels plus the farthest true wick extreme on each side.
        val supports = if (supportCandidates.size <= maximumLevelsPerSide) {
            supportCandidates
        } else {
            (supportCandidates.take((maximumLevelsPerSide - 1).coerceAtLeast(0)) +
                supportCandidates.minBy { it.price })
                .distinctBy { it.price }.sortedByDescending { it.price }
        }
        val resistances = if (resistanceCandidates.size <= maximumLevelsPerSide) {
            resistanceCandidates
        } else {
            (resistanceCandidates.take((maximumLevelsPerSide - 1).coerceAtLeast(0)) +
                resistanceCandidates.maxBy { it.price })
                .distinctBy { it.price }.sortedBy { it.price }
        }

        val support = supports.minByOrNull { abs(current.close - it.price) }
        val resistance = resistances.minByOrNull { abs(current.close - it.price) }

        val supportNear = support != null &&
            ((current.close >= support.lower - tolerance &&
                current.close - support.price <= averageRange * 1.10) ||
                (current.low <= support.upper + tolerance * 0.20 &&
                    current.close >= support.lower - tolerance))

        val resistanceNear = resistance != null &&
            ((current.close <= resistance.upper + tolerance &&
                resistance.price - current.close <= averageRange * 1.10) ||
                (current.high >= resistance.lower - tolerance * 0.20 &&
                    current.close <= resistance.upper + tolerance))

        val supportReject = support != null && supportNear &&
            support.touches >= 2 && support.rejections >= 1 &&
            current.low <= support.upper + tolerance * 0.20 &&
            current.close > support.price + tolerance * 0.10 &&
            current.bullish && current.closeLocation >= 0.62

        val resistanceReject = resistance != null && resistanceNear &&
            resistance.touches >= 2 && resistance.rejections >= 1 &&
            current.high >= resistance.lower - tolerance * 0.20 &&
            current.close < resistance.price - tolerance * 0.10 &&
            current.bearish && current.closeLocation <= 0.38

        val supportBreak = all.any { it.brokeDownNow }
        val resistanceBreak = all.any { it.brokeUpNow }

        val warning = when {
            supportReject -> "STRONG SUPPORT REJECTION • POSSIBLE CALL"
            resistanceReject -> "STRONG RESISTANCE REJECTION • POSSIBLE PUT"
            supportBreak -> "SUPPORT BROKEN • ROLE REVERSED TO RESISTANCE"
            resistanceBreak -> "RESISTANCE BROKEN • ROLE REVERSED TO SUPPORT"
            supportNear -> "STRONG SUPPORT ZONE • ${support?.touches ?: 0} DISTINCT TOUCHES • WAIT"
            resistanceNear -> "STRONG RESISTANCE ZONE • ${resistance?.touches ?: 0} DISTINCT TOUCHES • WAIT"
            else -> "NO CONFIRMED STRONG SUPPORT/RESISTANCE NEAR PRICE"
        }

        fun asPriceZone(zone: Zone) = PriceZone(
            zone.upper, zone.lower, zone.price, zone.touches,
            zone.rejections, zone.strength, abs(current.close - zone.price)
        )

        return PriceLevelSnapshot(
            supportPrice = support?.price,
            resistancePrice = resistance?.price,
            supportStrength = support?.strength ?: 0,
            resistanceStrength = resistance?.strength ?: 0,
            supportTouches = support?.touches ?: 0,
            resistanceTouches = resistance?.touches ?: 0,
            supportNear = supportNear,
            resistanceNear = resistanceNear,
            supportRejection = supportReject,
            resistanceRejection = resistanceReject,
            supportBreakConfirmed = supportBreak,
            resistanceBreakConfirmed = resistanceBreak,
            warning = warning,
            supportLower = support?.lower,
            supportUpper = support?.upper,
            resistanceLower = resistance?.lower,
            resistanceUpper = resistance?.upper,
            supportZone = support?.let(::asPriceZone),
            resistanceZone = resistance?.let(::asPriceZone),
            supportZones = supports.map(::asPriceZone),
            resistanceZones = resistances.map(::asPriceZone)
        )
    }
}

data class PriceLevelSnapshot(
    val supportPrice: Double? = null,
    val resistancePrice: Double? = null,
    val supportStrength: Int = 0,
    val resistanceStrength: Int = 0,
    val supportTouches: Int = 0,
    val resistanceTouches: Int = 0,
    val supportNear: Boolean = false,
    val resistanceNear: Boolean = false,
    val supportRejection: Boolean = false,
    val resistanceRejection: Boolean = false,
    val supportBreakConfirmed: Boolean = false,
    val resistanceBreakConfirmed: Boolean = false,
    val warning: String = "NOT ENOUGH CANDLES",
    val supportLower: Double? = null,
    val supportUpper: Double? = null,
    val resistanceLower: Double? = null,
    val resistanceUpper: Double? = null,
    val supportZone: PriceZone? = null,
    val resistanceZone: PriceZone? = null,
    val supportZones: List<PriceZone> = emptyList(),
    val resistanceZones: List<PriceZone> = emptyList()
)

data class PriceZone(
    val topPrice: Double,
    val bottomPrice: Double,
    val centerPrice: Double,
    val touchCount: Int,
    val rejectionCount: Int,
    val strengthScore: Int,
    val distanceFromCurrentPrice: Double
)
