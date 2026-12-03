package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/**
 * Closed-candle visual-style S/R detector.
 * Swing pivots and independent wick-rejection reactions are clustered into zones.
 * An instance may be reused between candle closes to apply mild hysteresis to displayed zones.
 */
class PriceLevelAnalyzer(
    private val lookback: Int = 120,
    private val toleranceRangeFactor: Double = 0.24,
    private val minimumTouches: Int = 2
) {
    private data class Reaction(
        val index: Int,
        val price: Double,
        val rejectionWeight: Int,
        val isRejection: Boolean
    )

    private data class Zone(
        val price: Double,
        val touches: Int,
        val rejections: Int,
        val strength: Int,
        val lower: Double,
        val upper: Double,
        val lastTouchIndex: Int,
        val rank: Double
    )

    private var previousSnapshot: PriceLevelSnapshot? = null

    fun analyze(input: List<Candle>): PriceLevelSnapshot {
        val candles = input.takeLast(lookback)
        if (candles.size < 8) return PriceLevelSnapshot()
        val current = candles.last()
        val avgRange = candles.takeLast(20).map { it.range }.average().coerceAtLeast(1e-9)
        val tolerance = max(avgRange * toleranceRangeFactor, abs(current.close) * 0.00001)
        val highs = mutableListOf<Reaction>()
        val lows = mutableListOf<Reaction>()

        // Two candles on each side confirm a swing. Wick reactions are also retained
        // when the candle is not the absolute local extreme.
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
            val left = candles.getOrNull(i - 2)
            val left1 = candles.getOrNull(i - 1)
            val right1 = candles.getOrNull(i + 1)
            val right2 = candles.getOrNull(i + 2)
            val swingHigh = left != null && left1 != null && right1 != null && right2 != null &&
                c.high >= max(left.high, left1.high) && c.high > max(right1.high, right2.high)
            val swingLow = left != null && left1 != null && right1 != null && right2 != null &&
                c.low <= minOf(left.low, left1.low) && c.low < minOf(right1.low, right2.low)

            // Direction matters: a support reaction must be approached from above;
            // a resistance reaction must be approached from below.
            val previousClose = candles[i - 1].close
            val approachedFromAbove = previousClose > c.low + tolerance * 0.05
            val approachedFromBelow = previousClose < c.high - tolerance * 0.05

            if ((swingHigh || bearReject || sharpBear) && approachedFromBelow) {
                val weight = when {
                    bearReject -> 3
                    sharpBear -> 2
                    else -> 1
                }
                highs += Reaction(i, c.high, weight, bearReject || sharpBear)
            }
            if ((swingLow || bullReject || sharpBull) && approachedFromAbove) {
                val weight = when {
                    bullReject -> 3
                    sharpBull -> 2
                    else -> 1
                }
                lows += Reaction(i, c.low, weight, bullReject || sharpBull)
            }
        }

        fun buildZones(points: List<Reaction>, isSupport: Boolean): List<Zone> {
            // A confirmed two-close break changes the level's role. Keep a historical
            // touch in its old role only if the latest confirmed direction still agrees.
            val roleValidPoints = points.filter { reaction ->
                var roleStillValid = true
                var closesBeyond = 0
                for (j in reaction.index + 1..candles.lastIndex) {
                    val beyond = if (isSupport) {
                        candles[j].close < reaction.price - tolerance * 0.60
                    } else {
                        candles[j].close > reaction.price + tolerance * 0.60
                    }
                    if (beyond) {
                        closesBeyond++
                        if (closesBeyond >= 2) roleStillValid = false
                    } else {
                        val reclaimed = if (isSupport) {
                            candles[j].close > reaction.price + tolerance * 0.60
                        } else {
                            candles[j].close < reaction.price - tolerance * 0.60
                        }
                        if (reclaimed) roleStillValid = true
                        closesBeyond = 0
                    }
                }
                roleStillValid
            }
            // Cluster around a running centre (not the previous point) to avoid chain merging.
            val clusters = mutableListOf<MutableList<Reaction>>()
            for (point in roleValidPoints.sortedBy { it.price }) {
                val cluster = clusters.lastOrNull()
                val center = cluster?.let { group ->
                    group.sumOf { it.price * it.rejectionWeight } /
                        group.sumOf { it.rejectionWeight }.coerceAtLeast(1)
                }
                if (cluster != null && center != null && abs(point.price - center) <= tolerance) {
                    cluster += point
                } else {
                    clusters += mutableListOf(point)
                }
            }
            return clusters.mapNotNull { group ->
                // Multiple nearby candles in one continuous reaction are one touch.
                val unique = mutableListOf<Reaction>()
                for (reaction in group.sortedBy { it.index }) {
                    val prior = unique.lastOrNull()
                    if (prior == null || reaction.index - prior.index >= 2) unique += reaction
                    else if (reaction.rejectionWeight > prior.rejectionWeight) {
                        unique[unique.lastIndex] = reaction
                    }
                }
                if (unique.size < minimumTouches) return@mapNotNull null
                val totalWeight = unique.sumOf { it.rejectionWeight }
                val center = unique.sumOf { it.price * it.rejectionWeight } / totalWeight.coerceAtLeast(1)
                val touches = unique.size
                val rejections = unique.count { it.isRejection }
                val recency = unique.maxOf { it.index }.toDouble() / (candles.size - 1).coerceAtLeast(1)
                val touchScore = (touches * 10).coerceAtMost(40)
                val wickScore = (unique.sumOf { it.rejectionWeight } * 6).coerceAtMost(30)
                val recencyScore = (recency * 20).toInt()
                val strength = (touchScore + wickScore + recencyScore).coerceIn(0, 100)
                val distance = abs(current.close - center) / tolerance
                val proximity = 100.0 / (1.0 + distance)
                val rank = proximity * 0.42 + strength * 0.38 + recency * 20.0
                Zone(center, touches, rejections, strength, center - tolerance * 0.60,
                    center + tolerance * 0.60, unique.maxOf { it.index }, rank)
            }
        }

        val support = buildZones(lows, isSupport = true)
            .filter { it.price <= current.close + tolerance }
            .maxByOrNull { it.rank }
        val resistance = buildZones(highs, isSupport = false)
            .filter { it.price >= current.close - tolerance }
            .maxByOrNull { it.rank }

        val stableSupport = stabilize(support, previousSnapshot?.supportPrice, tolerance)
        val stableResistance = stabilize(resistance, previousSnapshot?.resistancePrice, tolerance)
        val supportNear = stableSupport != null &&
            ((current.close >= stableSupport.price - tolerance &&
                current.close - stableSupport.price <= avgRange * 0.90) ||
                (current.low <= stableSupport.upper + tolerance * 0.20 &&
                    current.close >= stableSupport.lower - tolerance))
        val resistanceNear = stableResistance != null &&
            ((current.close <= stableResistance.price + tolerance &&
                stableResistance.price - current.close <= avgRange * 0.90) ||
                (current.high >= stableResistance.lower - tolerance * 0.20 &&
                    current.close <= stableResistance.upper + tolerance))

        val supportReject = stableSupport != null && stableSupport.touches >= 3 &&
            stableSupport.rejections >= 2 && stableSupport.strength >= 55 && supportNear &&
            current.low <= stableSupport.upper + tolerance * 0.20 &&
            current.close > stableSupport.price + tolerance * 0.12 &&
            current.bullish && current.closeLocation >= 0.62 &&
            current.lowerWick >= current.body * 0.25
        val resistanceReject = stableResistance != null && stableResistance.touches >= 3 &&
            stableResistance.rejections >= 2 && stableResistance.strength >= 55 && resistanceNear &&
            current.high >= stableResistance.lower - tolerance * 0.20 &&
            current.close < stableResistance.price - tolerance * 0.12 &&
            current.bearish && current.closeLocation <= 0.38 &&
            current.upperWick >= current.body * 0.25

        val previous = candles.getOrNull(candles.lastIndex - 1)
        val supportBreak = stableSupport != null && previous != null &&
            previous.close < stableSupport.lower && current.close < stableSupport.lower
        val resistanceBreak = stableResistance != null && previous != null &&
            previous.close > stableResistance.upper && current.close > stableResistance.upper
        val warning = when {
            supportReject -> "STRONG SUPPORT REJECTION • POSSIBLE CALL"
            resistanceReject -> "STRONG RESISTANCE REJECTION • POSSIBLE PUT"
            stableSupport != null && supportNear && !supportBreak ->
                "SUPPORT ZONE • ${stableSupport.touches} TOUCHES • WAIT FOR REJECTION OR BREAK"
            stableResistance != null && resistanceNear && !resistanceBreak ->
                "RESISTANCE ZONE • ${stableResistance.touches} TOUCHES • WAIT FOR REJECTION OR BREAK"
            supportBreak -> "SUPPORT BROKEN • TWO CLOSED CANDLES"
            resistanceBreak -> "RESISTANCE BROKEN • TWO CLOSED CANDLES"
            else -> "NO STRONG LEVEL NEAR CURRENT PRICE"
        }

        return PriceLevelSnapshot(
            supportPrice = stableSupport?.price,
            resistancePrice = stableResistance?.price,
            supportStrength = stableSupport?.strength ?: 0,
            resistanceStrength = stableResistance?.strength ?: 0,
            supportTouches = stableSupport?.touches ?: 0,
            resistanceTouches = stableResistance?.touches ?: 0,
            supportNear = supportNear && (stableSupport?.strength ?: 0) >= 40,
            resistanceNear = resistanceNear && (stableResistance?.strength ?: 0) >= 40,
            supportRejection = supportReject,
            resistanceRejection = resistanceReject,
            supportBreakConfirmed = supportBreak,
            resistanceBreakConfirmed = resistanceBreak,
            warning = warning,
            supportLower = stableSupport?.lower,
            supportUpper = stableSupport?.upper,
            resistanceLower = stableResistance?.lower,
            resistanceUpper = stableResistance?.upper,
            supportZone = stableSupport?.let {
                PriceZone(
                    topPrice = it.upper,
                    bottomPrice = it.lower,
                    centerPrice = it.price,
                    touchCount = it.touches,
                    rejectionCount = it.rejections,
                    strengthScore = it.strength,
                    distanceFromCurrentPrice = abs(current.close - it.price)
                )
            },
            resistanceZone = stableResistance?.let {
                PriceZone(
                    topPrice = it.upper,
                    bottomPrice = it.lower,
                    centerPrice = it.price,
                    touchCount = it.touches,
                    rejectionCount = it.rejections,
                    strengthScore = it.strength,
                    distanceFromCurrentPrice = abs(current.close - it.price)
                )
            }
        ).also { previousSnapshot = it }
    }

    /**
     * Candle-close hysteresis: nearby newly calculated zones are blended with the
     * previous displayed zone. A distant replacement is accepted only from the new
     * completed-candle analysis; no raw screen frame can move the overlay.
     */
    private fun stabilize(candidate: Zone?, previousPrice: Double?, tolerance: Double): Zone? {
        if (candidate == null || previousPrice == null ||
            abs(candidate.price - previousPrice) > tolerance * 2.5
        ) return candidate
        val blendedPrice = candidate.price * 0.70 + previousPrice * 0.30
        val shift = blendedPrice - candidate.price
        return candidate.copy(
            price = blendedPrice,
            lower = candidate.lower + shift,
            upper = candidate.upper + shift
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
    val resistanceZone: PriceZone? = null
)


/** Structured S&R zone model exposed to consumers without changing signal rules. */
data class PriceZone(
    val topPrice: Double,
    val bottomPrice: Double,
    val centerPrice: Double,
    val touchCount: Int,
    val rejectionCount: Int,
    val strengthScore: Int,
    val distanceFromCurrentPrice: Double
)
