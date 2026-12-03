package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/**
 * Multi-level closed-candle S/R detector.
 * Two consecutive closes beyond a zone reverse its role:
 * broken support becomes resistance; broken resistance becomes support.
 */
class PriceLevelAnalyzer(
    private val lookback: Int = 120,
    private val toleranceRangeFactor: Double = 0.24,
    private val minimumTouches: Int = 2,
    private val maximumLevelsPerSide: Int = 8
) {
    private data class Reaction(
        val index: Int, val price: Double, val weight: Int, val rejection: Boolean,
        val zoneLower: Double, val zoneUpper: Double
    )
    private enum class LevelRole { SUPPORT, RESISTANCE }
    private data class Zone(
        val price: Double, val touches: Int, val rejections: Int, val strength: Int,
        val lower: Double, val upper: Double, val rank: Double, val role: LevelRole,
        val brokeDownNow: Boolean, val brokeUpNow: Boolean
    )

    fun analyze(input: List<Candle>): PriceLevelSnapshot {
        val candles = input.takeLast(lookback)
        if (candles.size < 8) return PriceLevelSnapshot()
        val current = candles.last()
        val averageRange = candles.takeLast(20).map { it.range }.average().coerceAtLeast(1e-9)
        val tolerance = max(averageRange * toleranceRangeFactor, abs(current.close) * 0.00001)
        val lows = mutableListOf<Reaction>()
        val highs = mutableListOf<Reaction>()

        for (i in 1 until candles.lastIndex) {
            val c = candles[i]
            val lowerRatio = c.lowerWick / c.range
            val upperRatio = c.upperWick / c.range
            val bullReject = lowerRatio >= 0.34 && c.closeLocation >= 0.58 &&
                c.lowerWick >= max(c.body * 0.75, c.range * 0.18)
            val bearReject = upperRatio >= 0.34 && c.closeLocation <= 0.42 &&
                c.upperWick >= max(c.body * 0.75, c.range * 0.18)
            val sharpBull = c.bullish && c.closeLocation >= 0.82 && c.bodyRatio >= 0.45
            val sharpBear = c.bearish && c.closeLocation <= 0.18 && c.bodyRatio >= 0.45
            val l2 = candles.getOrNull(i - 2); val l1 = candles.getOrNull(i - 1)
            val r1 = candles.getOrNull(i + 1); val r2 = candles.getOrNull(i + 2)
            val swingHigh = l2 != null && l1 != null && r1 != null && r2 != null &&
                c.high >= max(l2.high, l1.high) && c.high > max(r1.high, r2.high)
            val swingLow = l2 != null && l1 != null && r1 != null && r2 != null &&
                c.low <= minOf(l2.low, l1.low) && c.low < minOf(r1.low, r2.low)
            if ((swingHigh || bearReject || sharpBear) && candles[i - 1].close < c.high - tolerance * 0.05)
                highs += Reaction(
                    i, c.high, if (bearReject) 3 else if (sharpBear) 2 else 1,
                    bearReject || sharpBear, minOf(c.open, c.close), c.high
                )
            if ((swingLow || bullReject || sharpBull) && candles[i - 1].close > c.low + tolerance * 0.05)
                lows += Reaction(
                    i, c.low, if (bullReject) 3 else if (sharpBull) 2 else 1,
                    bullReject || sharpBull, c.low, maxOf(c.open, c.close)
                )
        }

        fun buildZones(points: List<Reaction>, originalRole: LevelRole): List<Zone> {
            val clusters = mutableListOf<MutableList<Reaction>>()
            for (point in points.sortedBy { it.price }) {
                val group = clusters.lastOrNull()
                val center = group?.let { g -> g.sumOf { it.price * it.weight } / g.sumOf { it.weight }.coerceAtLeast(1) }
                if (group != null && center != null && abs(point.price - center) <= tolerance) group += point
                else clusters += mutableListOf(point)
            }
            return clusters.mapNotNull { group ->
                val unique = mutableListOf<Reaction>()
                for (r in group.sortedBy { it.index }) {
                    val prior = unique.lastOrNull()
                    if (prior == null || r.index - prior.index >= 2) unique += r
                    else if (r.weight > prior.weight) unique[unique.lastIndex] = r
                }
                if (unique.size < minimumTouches) return@mapNotNull null
                val weight = unique.sumOf { it.weight }.coerceAtLeast(1)
                val center = unique.sumOf { it.price * it.weight } / weight
                // Build a real horizontal band from the reaction candles:
                // support spans lower-wick tip to the lower body edge; resistance
                // spans the upper body edge to the upper-wick tip. Average boundaries
                // across distinct touches, then cap excessive width.
                val rawLower = unique.sumOf { it.zoneLower * it.weight } / weight
                val rawUpper = unique.sumOf { it.zoneUpper * it.weight } / weight
                val halfWidthLimit = averageRange * 0.55
                var lower = maxOf(rawLower, center - halfWidthLimit)
                var upper = minOf(rawUpper, center + halfWidthLimit)
                if (upper - lower < tolerance * 0.50) {
                    if (originalRole == LevelRole.SUPPORT) {
                        lower = center
                        upper = minOf(center + tolerance * 0.50, center + halfWidthLimit)
                    } else {
                        lower = maxOf(center - tolerance * 0.50, center - halfWidthLimit)
                        upper = center
                    }
                }

                // Track the most recent confirmed breakout direction after the first touch.
                var above = 0; var below = 0; var lastBreak: LevelRole? = null
                for (index in (unique.minOf { it.index } + 1)..candles.lastIndex) {
                    val close = candles[index].close
                    when {
                        close > upper + tolerance * 0.20 -> {
                            above++; below = 0
                            if (above >= 2) lastBreak = LevelRole.SUPPORT
                        }
                        close < lower - tolerance * 0.20 -> {
                            below++; above = 0
                            if (below >= 2) lastBreak = LevelRole.RESISTANCE
                        }
                        else -> { above = 0; below = 0 }
                    }
                }
                val role = lastBreak ?: originalRole
                val recency = unique.maxOf { it.index }.toDouble() / (candles.size - 1).coerceAtLeast(1)
                val strength = ((unique.size * 10).coerceAtMost(40) +
                    (weight * 6).coerceAtMost(30) + (recency * 20).toInt()).coerceIn(0, 100)
                val rank = (100.0 / (1.0 + abs(current.close - center) / tolerance)) * 0.42 +
                    strength * 0.38 + recency * 20.0
                val downNow = originalRole == LevelRole.SUPPORT && candles.size >= 2 &&
                    candles[candles.lastIndex - 1].close < lower && current.close < lower
                val upNow = originalRole == LevelRole.RESISTANCE && candles.size >= 2 &&
                    candles[candles.lastIndex - 1].close > upper && current.close > upper
                Zone(center, unique.size, unique.count { it.rejection }, strength, lower, upper,
                    rank, role, downNow, upNow)
            }
        }

        val all = buildZones(lows, LevelRole.SUPPORT) + buildZones(highs, LevelRole.RESISTANCE)

        // A single M1 candle must not create two separate displayed levels from its
        // high/low reactions. Keep the stronger zone and enforce a global price gap
        // across BOTH support and resistance candidates.
        val minimumLevelGap = averageRange * 1.15
        val separated = mutableListOf<Zone>()
        for (candidate in all.sortedByDescending { it.rank }) {
            val isDuplicateOfNearbyZone = separated.any {
                abs(candidate.price - it.price) < minimumLevelGap
            }
            if (!isDuplicateOfNearbyZone) separated += candidate
        }

        val supports = separated.filter {
            it.role == LevelRole.SUPPORT && it.price <= current.close + tolerance
        }.take(maximumLevelsPerSide).sortedByDescending { it.price }
        val resistances = separated.filter {
            it.role == LevelRole.RESISTANCE && it.price >= current.close - tolerance
        }.take(maximumLevelsPerSide).sortedBy { it.price }
        val support = supports.minByOrNull { abs(current.close - it.price) }
        val resistance = resistances.minByOrNull { abs(current.close - it.price) }
        val supportNear = support != null && (
            (current.close >= support.price - tolerance && current.close - support.price <= averageRange * 0.90) ||
            (current.low <= support.upper + tolerance * 0.20 && current.close >= support.lower - tolerance))
        val resistanceNear = resistance != null && (
            (current.close <= resistance.price + tolerance && resistance.price - current.close <= averageRange * 0.90) ||
            (current.high >= resistance.lower - tolerance * 0.20 && current.close <= resistance.upper + tolerance))
        val supportReject = support != null && support.touches >= 3 && support.rejections >= 2 &&
            support.strength >= 55 && supportNear && current.low <= support.upper + tolerance * 0.20 &&
            current.close > support.price + tolerance * 0.12 && current.bullish &&
            current.closeLocation >= 0.62 && current.lowerWick >= current.body * 0.25
        val resistanceReject = resistance != null && resistance.touches >= 3 && resistance.rejections >= 2 &&
            resistance.strength >= 55 && resistanceNear && current.high >= resistance.lower - tolerance * 0.20 &&
            current.close < resistance.price - tolerance * 0.12 && current.bearish &&
            current.closeLocation <= 0.38 && current.upperWick >= current.body * 0.25
        val supportBreak = all.any { it.brokeDownNow }
        val resistanceBreak = all.any { it.brokeUpNow }
        val warning = when {
            supportReject -> "STRONG SUPPORT REJECTION • POSSIBLE CALL"
            resistanceReject -> "STRONG RESISTANCE REJECTION • POSSIBLE PUT"
            supportBreak -> "SUPPORT BROKEN • ROLE REVERSED TO RESISTANCE"
            resistanceBreak -> "RESISTANCE BROKEN • ROLE REVERSED TO SUPPORT"
            supportNear -> "SUPPORT ZONE • ${support?.touches ?: 0} TOUCHES • WAIT FOR REJECTION OR BREAK"
            resistanceNear -> "RESISTANCE ZONE • ${resistance?.touches ?: 0} TOUCHES • WAIT FOR REJECTION OR BREAK"
            else -> "MULTIPLE SUPPORT/RESISTANCE LEVELS SCANNED"
        }
        fun asPriceZone(z: Zone) = PriceZone(z.upper, z.lower, z.price, z.touches,
            z.rejections, z.strength, abs(current.close - z.price))
        return PriceLevelSnapshot(
            supportPrice = support?.price, resistancePrice = resistance?.price,
            supportStrength = support?.strength ?: 0, resistanceStrength = resistance?.strength ?: 0,
            supportTouches = support?.touches ?: 0, resistanceTouches = resistance?.touches ?: 0,
            supportNear = supportNear && (support?.strength ?: 0) >= 40,
            resistanceNear = resistanceNear && (resistance?.strength ?: 0) >= 40,
            supportRejection = supportReject, resistanceRejection = resistanceReject,
            supportBreakConfirmed = supportBreak, resistanceBreakConfirmed = resistanceBreak,
            warning = warning, supportLower = support?.lower, supportUpper = support?.upper,
            resistanceLower = resistance?.lower, resistanceUpper = resistance?.upper,
            supportZone = support?.let(::asPriceZone), resistanceZone = resistance?.let(::asPriceZone),
            supportZones = supports.map(::asPriceZone), resistanceZones = resistances.map(::asPriceZone)
        )
    }
}

data class PriceLevelSnapshot(
    val supportPrice: Double? = null, val resistancePrice: Double? = null,
    val supportStrength: Int = 0, val resistanceStrength: Int = 0,
    val supportTouches: Int = 0, val resistanceTouches: Int = 0,
    val supportNear: Boolean = false, val resistanceNear: Boolean = false,
    val supportRejection: Boolean = false, val resistanceRejection: Boolean = false,
    val supportBreakConfirmed: Boolean = false, val resistanceBreakConfirmed: Boolean = false,
    val warning: String = "NOT ENOUGH CANDLES",
    val supportLower: Double? = null, val supportUpper: Double? = null,
    val resistanceLower: Double? = null, val resistanceUpper: Double? = null,
    val supportZone: PriceZone? = null, val resistanceZone: PriceZone? = null,
    val supportZones: List<PriceZone> = emptyList(),
    val resistanceZones: List<PriceZone> = emptyList()
)

data class PriceZone(
    val topPrice: Double, val bottomPrice: Double, val centerPrice: Double,
    val touchCount: Int, val rejectionCount: Int, val strengthScore: Int,
    val distanceFromCurrentPrice: Double
)
