
package com.example.model

import android.graphics.Bitmap

enum class TrendDirection(val label: String) {
    BULLISH("Bullish"),
    BEARISH("Bearish"),
    SIDEWAYS("Sideways"),
}

enum class SignalAction(val label: String) {
    CALL("CALL"),
    PUT("PUT"),
    WAIT("WAIT"),
}

enum class ZoneType {
    SUPPORT,
    RESISTANCE,
}

enum class ZoneStrength(val label: String) {
    IMMEDIATE("Immediate"),
    STRONG("Strong"),
}

enum class AnalyzerMode(val label: String) {
    LIVE_SCREEN_SCAN("Live Screen Scan"),
    CAPTURED_FRAME("Captured Frame"),
    SAMPLE_SCENARIO("Sample Scenario"),
    OCR_FALLBACK("OCR Fallback Mode"),
}

enum class ThemePreference(val label: String) {
    DARK("Obsidian Dark"),
    LIGHT("Crisp Light"),
    SYSTEM("System Default"),
}

enum class SampleScenarioType(
    val title: String,
    val subtitle: String,
    val pair: String,
) {
    BULLISH_SUPPORT_BOUNCE(
        title = "Bullish Support Bounce",
        subtitle = "CALL setup: EMA 9/21 + RSI + MACD + support rejection",
        pair = "EUR/USD (OTC)",
    ),
    BEARISH_RESISTANCE_REJECT(
        title = "Bearish Resistance Rejection",
        subtitle = "PUT setup: EMA 9/21 + RSI + MACD + resistance rejection",
        pair = "GBP/JPY (OTC)",
    ),
    CHOPPY_SIDEWAYS_WAIT(
        title = "Choppy Consolidation",
        subtitle = "WAIT setup: flat EMAs, weak momentum and alternating candles",
        pair = "USD/BRL (OTC)",
    ),
    OCR_MISSING_LABELS_FALLBACK(
        title = "Partial OCR Fallback",
        subtitle = "Graceful fallback when price scale / pair text is obscured or unreadable",
        pair = "UNKNOWN PAIR",
    ),
}

data class Candle(
    val index: Int,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double = 1.0,
) {
    val isBullish: Boolean get() = close >= open
    val bodySize: Double get() = kotlin.math.abs(close - open)
    val totalRange: Double get() = (high - low).coerceAtLeast(1e-9)
    val upperWick: Double get() = (high - maxOf(open, close)).coerceAtLeast(0.0)
    val lowerWick: Double get() = (minOf(open, close) - low).coerceAtLeast(0.0)
    val upperWickRatio: Double get() = upperWick / totalRange
    val lowerWickRatio: Double get() = lowerWick / totalRange
    val bodyRatio: Double get() = bodySize / totalRange
}

data class PriceZone(
    val price: Double,
    val type: ZoneType,
    val strength: ZoneStrength,
    val touchCount: Int,
    val rejectionScore: Double,
)

data class WickRejection(
    val hasBullishLowerWick: Boolean,
    val hasBearishUpperWick: Boolean,
    val lowerWickRatio: Double,
    val upperWickRatio: Double,
    val nearSupportZone: PriceZone?,
    val nearResistanceZone: PriceZone?,
    val statusSummary: String,
)

data class BuyerSellerPower(
    val buyerPercent: Int = 50,
    val sellerPercent: Int = 50,
    val lateWindowActive: Boolean = false,
    val summary: String = "Balanced buyer/seller power",
)

enum class CandlestickPattern(
    val displayName: String,
    val bias: TrendDirection,
) {
    HAMMER("Hammer", TrendDirection.BULLISH),
    INVERTED_HAMMER("Inverted Hammer", TrendDirection.BULLISH),
    BULLISH_ENGULFING("Bullish Engulfing", TrendDirection.BULLISH),
    BULLISH_HARAMI("Bullish Harami", TrendDirection.BULLISH),
    PIERCING_LINE("Piercing Line", TrendDirection.BULLISH),
    MORNING_STAR("Morning Star", TrendDirection.BULLISH),
    THREE_WHITE_SOLDIERS("Three White Soldiers", TrendDirection.BULLISH),
    TWEEZER_BOTTOM("Tweezer Bottom", TrendDirection.BULLISH),
    RISING_THREE_METHODS("Rising Three Methods", TrendDirection.BULLISH),
    BULLISH_MOMENTUM("Bullish Momentum", TrendDirection.BULLISH),
    SHOOTING_STAR("Shooting Star", TrendDirection.BEARISH),
    HANGING_MAN("Hanging Man", TrendDirection.BEARISH),
    BEARISH_ENGULFING("Bearish Engulfing", TrendDirection.BEARISH),
    BEARISH_HARAMI("Bearish Harami", TrendDirection.BEARISH),
    DARK_CLOUD_COVER("Dark Cloud Cover", TrendDirection.BEARISH),
    EVENING_STAR("Evening Star", TrendDirection.BEARISH),
    THREE_BLACK_CROWS("Three Black Crows", TrendDirection.BEARISH),
    TWEEZER_TOP("Tweezer Top", TrendDirection.BEARISH),
    FALLING_THREE_METHODS("Falling Three Methods", TrendDirection.BEARISH),
    BEARISH_MOMENTUM("Bearish Momentum", TrendDirection.BEARISH),
    DOJI_INDECISION("Doji / Indecision", TrendDirection.SIDEWAYS),
    DRAGONFLY_DOJI("Dragonfly Doji", TrendDirection.SIDEWAYS),
    GRAVESTONE_DOJI("Gravestone Doji", TrendDirection.SIDEWAYS),
    LONG_LEGGED_DOJI("Long-legged Doji", TrendDirection.SIDEWAYS),
    INSIDE_BAR("Inside Bar", TrendDirection.SIDEWAYS),
    OUTSIDE_BAR("Outside Bar", TrendDirection.SIDEWAYS),
    NEUTRAL("Neutral Candle", TrendDirection.SIDEWAYS),
}

data class IndicatorSnapshot(
    val ema9Series: List<Double>,
    val ema21Series: List<Double>,
    val currentEma9: Double,
    val previousEma9: Double,
    val currentEma21: Double,
    val previousEma21: Double,
    val atr: Double,
    val ema50Series: List<Double> = emptyList(),
    val currentEma50: Double = 0.0,
    val previousEma50: Double = 0.0,
    val rsi14: Double = 50.0,
    val macdLine: Double = 0.0,
    val macdSignal: Double = 0.0,
    val macdHistogram: Double = 0.0,
    val stochasticKSeries: List<Double> = emptyList(),
    val stochasticDSeries: List<Double> = emptyList(),
    val currentStochasticK: Double = 50.0,
    val previousStochasticK: Double = 50.0,
    val currentStochasticD: Double = 50.0,
    val previousStochasticD: Double = 50.0,
)

data class PriceScalePoint(
    val yPixel: Float,
    val price: Double,
)

data class OcrFrameReading(
    val pairName: String,
    val isOtc: Boolean,
    val currentPrice: Double?,
    val timeframeLabel: String,
    val candleCountdown: String?,
    val scalePoints: List<PriceScalePoint>,
    val ocrClarityScore: Double,
    val usedFallback: Boolean,
    val rawLabelsDetected: List<String>,
)

data class CriterionEvaluation(
    val name: String,
    val detail: String,
    val scoreEarned: Int,
    val maxScore: Int,
    val passed: Boolean,
    val bullishAligned: Boolean,
    val bearishAligned: Boolean,
)

data class SupportResistanceSummary(
    val immediateSupport: PriceZone?,
    val strongSupport: PriceZone?,
    val immediateResistance: PriceZone?,
    val strongResistance: PriceZone?,
    val allZones: List<PriceZone>,
)

data class SignalAnalysisResult(
    val timestampMs: Long,
    val mode: AnalyzerMode,
    val pairName: String,
    val isOtc: Boolean,
    val currentPrice: Double,
    val priceIsNormalizedFallback: Boolean,
    val timeframeLabel: String,
    val candleCountdown: String?,
    val trend: TrendDirection,
    val signal: SignalAction,
    val confidencePercent: Int,
    val thresholdPercent: Int = 65,
    val pattern: CandlestickPattern,
    val wickRejection: WickRejection,
    val indicators: IndicatorSnapshot,
    val srSummary: SupportResistanceSummary,
    val candles: List<Candle>,
    val criteria: List<CriterionEvaluation>,
    val decisionSummary: String,
    val ocrClarityScore: Double,
    val previewBitmap: Bitmap? = null,
    val buyerSellerPower: BuyerSellerPower = BuyerSellerPower(),

    // Independent SMC signal engine.
    val smcSignal: SignalAction = SignalAction.WAIT,
    val smcConfidencePercent: Int = 0,
    val smcDecisionSummary: String = "SMC waiting for structure",
    val smcStructure: String = "Not available",
    val smcStructureBreakPrice: Double? = null,
    val smcSwingHighPrice: Double? = null,
    val smcSwingLowPrice: Double? = null,
    val smcLiquiditySweep: String = "None",
    val smcFvgDirection: String = "None",
    val smcFvgLowerPrice: Double? = null,
    val smcFvgUpperPrice: Double? = null,
    val smcFvgActive: Boolean = false,
    val smcFvgStatus: String = "None",
    val smcFvgMitigationPercent: Double = 0.0,
    val smcOrderBlockDirection: String = "None",
    val smcOrderBlockLowerPrice: Double? = null,
    val smcOrderBlockUpperPrice: Double? = null,
    val smcOrderBlockRetested: Boolean = false,
    val smcOrderBlockStatus: String = "None",
    val smcOrderBlockFresh: Boolean = false,
    val smcOrderBlockMitigated: Boolean = false,
    val smcBullishPoints: Int = 0,
    val smcBearishPoints: Int = 0,
    val smcSummary: String = "SMC data not available",

    // Independent reversal detection engine.
    val reversalSignal: SignalAction = SignalAction.WAIT,
    val reversalConfidencePercent: Int = 0,
    val reversalPhase: String = "NO REVERSAL",
    val reversalEarlyWarning: Boolean = false,
    val reversalConfirmed: Boolean = false,
    val reversalSummary: String = "Waiting for reversal conditions",
)

data class SignalLogEntry(
    val id: Long,
    val timestampMs: Long,
    val pairName: String,
    val price: Double,
    val timeframe: String,
    val signal: SignalAction,
    val confidencePercent: Int,
    val trend: TrendDirection,
    val summary: String,
    val notificationSent: Boolean,
    val suppressedByCooldown: Boolean,
)

data class AnalyzerSettings(
    val scanIntervalMs: Long = 1200L,
    val alertCooldownSeconds: Int = 60,
    val hudCompactMode: Boolean = false,
    val hudEnabled: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val lateWindow20sTo5sEnabled: Boolean = false,
)

data class ScanStatus(
    val isScanning: Boolean = false,
    val isHudVisible: Boolean = false,
    val framesProcessed: Int = 0,
    val lastScanTimestampMs: Long = 0L,
    val lastNotificationTimestampMs: Long = 0L,
    val statusMessage: String = "Ready — grant permissions or test in Frame Lab",
)
