package com.priceaction.ai

data class Candle(
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val startTimeMillis: Long = 0L
) {
    init { require(high >= maxOf(open, close)); require(low <= minOf(open, close)); require(high >= low) }
    val range: Double get() = (high - low).coerceAtLeast(1e-9)
    val body: Double get() = kotlin.math.abs(close - open)
    val upperWick: Double get() = high - maxOf(open, close)
    val lowerWick: Double get() = minOf(open, close) - low
    val bullish: Boolean get() = close > open
    val bearish: Boolean get() = close < open
    val bodyRatio: Double get() = body / range
    val closeLocation: Double get() = (close - low) / range
}

enum class Direction { CALL, PUT, WAIT }
data class Signal(
    val direction: Direction,
    val confidence: Int,
    val reasons: List<String>,
    val buyingPressure: Int,
    val sellingPressure: Int,
    val candleType: String,
    val roundNumberEvent: String,
    val supportLevel: Double? = null,
    val resistanceLevel: Double? = null,
    val supportStrength: Int = 0,
    val resistanceStrength: Int = 0,
    val supportTouches: Int = 0,
    val resistanceTouches: Int = 0,
    val levelWarning: String = "NO STRONG LEVEL NEAR CURRENT PRICE"
)
