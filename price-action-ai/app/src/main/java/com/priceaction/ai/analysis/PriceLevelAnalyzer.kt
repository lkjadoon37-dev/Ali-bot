package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/**
 * Closed-candle support/resistance detector.
 * Levels are clustered into price zones; the live, still-forming candle is never used.
 */
class PriceLevelAnalyzer(
    private val lookback: Int = 120,
    private val toleranceRangeFactor: Double = 0.22,
    private val minimumTouches: Int = 2
) {
    private data class Pivot(
        val index: Int,
        val price: Double,
        val rejected: Boolean,
        val rejectionWeight: Int
    )

    private data class Zone(
        val price: Double,
        val touches: Int,
        val rejections: Int,
        val strength: Int,
        val lower: Double,
        val upper: Double,
        val lastTouchIndex: Int
    )

    fun analyze(input: List<Candle>): PriceLevelSnapshot {
        val candles = input.takeLast(lookback)
        if (candles.size < 8) return PriceLevelSnapshot()
        val current = candles.last()
        val avgRange = candles.takeLast(20).map { it.range }.average().coerceAtLeast(1e-9)
        val tolerance = max(avgRange * toleranceRangeFactor, abs(current.close) * 0.00001)
        val highs = mutableListOf<Pivot>()
        val lows = mutableListOf<Pivot>()

        // Two candles on either side confirm a swing and prevent frame-level noise.
        for (i in 2 until candles.lastIndex - 1) {
            val candle = candles[i]
            val left = candles.subList(i - 2, i)
            val right = candles.subList(i + 1, i + 3)
            val lowerWickRatio = candle.lowerWick / candle.range
            val upperWickRatio = candle.upperWick / candle.range
            val bullishRejection = lowerWickRatio >= 0.32 &&
                candle.closeLocation >= 0.58 && candle.lowerWick >= candle.body * 0.8
            val bearishRejection = upperWickRatio >= 0.32 &&
                candle.closeLocation <= 0.42 && candle.upperWick >= candle.body * 0.8
            val sharpBullReversal = candle.bullish && candle.closeLocation >= 0.78
            val sharpBearReversal = candle.bearish && candle.closeLocation <= 0.22

            if (candle.high >= left.maxOf { it.high } &&
                candle.high > right.maxOf { it.high }
            ) {
                val weight = when {
                    bearishRejection -> 3
                    sharpBearReversal -> 2
                    else -> 1
                }
                highs += Pivot(i, candle.high, bearishRejection || sharpBearReversal, weight)
            }
            if (candle.low <= left.minOf { it.low } &&
                candle.low < right.minOf { it.low }
            ) {
                val weight = when {
                    bullishRejection -> 3
                    sharpBullReversal -> 2
                    else -> 1
                }
                lows += Pivot(i, candle.low, bullishRejection || sharpBullReversal, weight)
            }
        }

        fun buildZones(points: List<Pivot>): List<Zone> {
            val clusters = mutableListOf<MutableList<Pivot>>()
            for (point in points.sortedBy { it.price }) {
                val cluster = clusters.lastOrNull()
                if (cluster != null &&
                    abs(point.price - cluster.map { it.price }.average()) <= tolerance
                ) {
                    cluster += point
                } else {
                    clusters += mutableListOf(point)
                }
            }
            return clusters.mapNotNull { cluster ->
                val unique = cluster.distinctBy { it.index }
                if (unique.size < minimumTouches) return@mapNotNull null
                val center = unique.map { it.price }.average()
                val touches = unique.size
                val rejectionWeight = unique.sumOf { it.rejectionWeight }
                val rejections = unique.count { it.rejected }
                val ageFraction = unique.maxOf { it.index }.toDouble() /
                    (candles.size - 1).coerceAtLeast(1)
                val recencyScore = (ageFraction * 20.0).toInt()
                val touchScore = (touches * 9).coerceAtMost(36)
                val wickScore = (rejectionWeight * 7).coerceAtMost(28)
                val strength = (touchScore + wickScore + recencyScore).coerceIn(0, 100)
                Zone(
                    price = center,
                    touches = touches,
                    rejections = rejections,
                    strength = strength,
                    lower = center - tolerance * 0.55,
                    upper = center + tolerance * 0.55,
                    lastTouchIndex = unique.maxOf { it.index }
                )
            }
        }

        val supportZones = buildZones(lows)
            .filter { it.price <= current.close + tolerance }
        val resistanceZones = buildZones(highs)
            .filter { it.price >= current.close - tolerance }

        // Prioritise the closest valid zone; strength and freshness break near-distance ties.
        fun rank(zone: Zone, support: Boolean): Double {
            val distance = abs(current.close - zone.price) / tolerance
            val proximity = 100.0 / (1.0 + distance)
            val fresh = zone.lastTouchIndex.toDouble() / (candles.size - 1).coerceAtLeast(1)
            return proximity * 0.55 + zone.strength * 0.35 + fresh * 10.0 +
                if (support) 0.001 else 0.0
        }
        val support = supportZones.maxByOrNull { rank(it, true) }
        val resistance = resistanceZones.maxByOrNull { rank(it, false) }
        val nearDistance = avgRange * 0.85
        val supportNear = support != null &&
            ((current.close >= support.price - tolerance &&
                current.close - support.price <= nearDistance) ||
                (current.low <= support.upper + tolerance * 0.20 &&
                    current.close >= support.lower - tolerance))
        val resistanceNear = resistance != null &&
            ((current.close <= resistance.price + tolerance &&
                resistance.price - current.close <= nearDistance) ||
                (current.high >= resistance.lower - tolerance * 0.20 &&
                    current.close <= resistance.upper + tolerance))

        // Strong signal confirmation remains deliberately stricter than zone display.
        val supportReject = support != null && support.touches >= 3 &&
            support.rejections >= 2 && support.strength >= 55 && supportNear &&
            current.low <= support.upper + tolerance * 0.20 &&
            current.close > support.price + tolerance * 0.12 &&
            current.bullish && current.closeLocation >= 0.62 &&
            current.lowerWick >= current.body * 0.25
        val resistanceReject = resistance != null && resistance.touches >= 3 &&
            resistance.rejections >= 2 && resistance.strength >= 55 && resistanceNear &&
            current.high >= resistance.lower - tolerance * 0.20 &&
            current.close < resistance.price - tolerance * 0.12 &&
            current.bearish && current.closeLocation <= 0.38 &&
            current.upperWick >= current.body * 0.25

        val previous = candles.getOrNull(candles.lastIndex - 1)
        val supportBreak = support != null && previous != null &&
            previous.close < support.lower && current.close < support.lower
        val resistanceBreak = resistance != null && previous != null &&
            previous.close > resistance.upper && current.close > resistance.upper

        val warning = when {
            supportReject -> "STRONG SUPPORT REJECTION • POSSIBLE CALL"
            resistanceReject -> "STRONG RESISTANCE REJECTION • POSSIBLE PUT"
            support != null && supportNear && !supportBreak ->
                "SUPPORT ZONE • ${support.touches} TOUCHES • WAIT FOR REJECTION OR BREAK"
            resistance != null && resistanceNear && !resistanceBreak ->
                "RESISTANCE ZONE • ${resistance.touches} TOUCHES • WAIT FOR REJECTION OR BREAK"
            supportBreak -> "SUPPORT BROKEN • TWO CLOSED CANDLES"
            resistanceBreak -> "RESISTANCE BROKEN • TWO CLOSED CANDLES"
            else -> "NO STRONG LEVEL NEAR CURRENT PRICE"
        }

        return PriceLevelSnapshot(
            supportPrice = support?.price,
            resistancePrice = resistance?.price,
            supportStrength = support?.strength ?: 0,
            resistanceStrength = resistance?.strength ?: 0,
            supportTouches = support?.touches ?: 0,
            resistanceTouches = resistance?.touches ?: 0,
            supportNear = supportNear && (support?.strength ?: 0) >= 40,
            resistanceNear = resistanceNear && (resistance?.strength ?: 0) >= 40,
            supportRejection = supportReject,
            resistanceRejection = resistanceReject,
            supportBreakConfirmed = supportBreak,
            resistanceBreakConfirmed = resistanceBreak,
            warning = warning,
            supportLower = support?.lower,
            supportUpper = support?.upper,
            resistanceLower = resistance?.lower,
            resistanceUpper = resistance?.upper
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
    val resistanceUpper: Double? = null
)
