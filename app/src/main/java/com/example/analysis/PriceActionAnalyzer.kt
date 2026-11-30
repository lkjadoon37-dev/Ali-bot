
package com.example.analysis

import com.example.model.Candle
import com.example.model.CandlestickPattern
import com.example.model.PriceZone
import com.example.model.SupportResistanceSummary
import com.example.model.TrendDirection
import com.example.model.WickRejection
import kotlin.math.abs

data class BuyerSellerPowerAssessment(
    val buyerPowerPercent: Int,
    val sellerPowerPercent: Int,
    val isLateWindowActive: Boolean,
    val summary: String,
)

object PriceActionAnalyzer {

    fun detectPattern(candles: List<Candle>): CandlestickPattern {
        if (candles.isEmpty()) return CandlestickPattern.NEUTRAL

        val cur = candles.last()
        val prev = candles.getOrNull(candles.lastIndex - 1)

        if (
            cur.bodyRatio <= 0.14 &&
            cur.lowerWickRatio < 0.55 &&
            cur.upperWickRatio < 0.55
        ) {
            return CandlestickPattern.DOJI_INDECISION
        }

        if (
            prev != null &&
            !prev.isBullish &&
            cur.isBullish &&
            cur.open <= prev.close + prev.bodySize * 0.15 &&
            cur.close >= prev.open &&
            cur.bodySize > prev.bodySize * 1.05
        ) {
            return CandlestickPattern.BULLISH_ENGULFING
        }

        if (
            prev != null &&
            prev.isBullish &&
            !cur.isBullish &&
            cur.open >= prev.close - prev.bodySize * 0.15 &&
            cur.close <= prev.open &&
            cur.bodySize > prev.bodySize * 1.05
        ) {
            return CandlestickPattern.BEARISH_ENGULFING
        }

        if (
            cur.lowerWickRatio >= 0.35 &&
            cur.upperWickRatio <= 0.35 &&
            cur.lowerWick >= cur.bodySize * 1.15
        ) {
            return CandlestickPattern.HAMMER
        }

        if (
            cur.upperWickRatio >= 0.35 &&
            cur.lowerWickRatio <= 0.35 &&
            cur.upperWick >= cur.bodySize * 1.15
        ) {
            return CandlestickPattern.SHOOTING_STAR
        }

        if (
            cur.isBullish &&
            cur.bodyRatio >= 0.60 &&
            cur.upperWickRatio <= 0.20
        ) {
            return CandlestickPattern.BULLISH_MOMENTUM
        }

        if (
            !cur.isBullish &&
            cur.bodyRatio >= 0.60 &&
            cur.lowerWickRatio <= 0.20
        ) {
            return CandlestickPattern.BEARISH_MOMENTUM
        }

        return CandlestickPattern.NEUTRAL
    }

    fun analyzeWickRejection(
        candles: List<Candle>,
        srSummary: SupportResistanceSummary,
        atr: Double,
    ): WickRejection {

        if (candles.isEmpty()) {
            return WickRejection(
                hasBullishLowerWick = false,
                hasBearishUpperWick = false,
                lowerWickRatio = 0.0,
                upperWickRatio = 0.0,
                nearSupportZone = null,
                nearResistanceZone = null,
                statusSummary = "Insufficient candle data"
            )
        }

        val recent = candles.takeLast(3)
        val cur = candles.last()

        val safeAtr = if (atr.isFinite() && atr > 0.0) {
            atr
        } else {
            abs(cur.close) * 0.0008
        }

        val proximityTolerance =
            (safeAtr * 1.35).coerceAtLeast(abs(cur.close) * 0.0005)

        val supportCandidates = listOfNotNull(
            srSummary.immediateSupport,
            srSummary.strongSupport
        )

        val resistanceCandidates = listOfNotNull(
            srSummary.immediateResistance,
            srSummary.strongResistance
        )

        fun nearestSupport(candle: Candle): PriceZone? {
            return supportCandidates.minByOrNull {
                abs(candle.low - it.price)
            }?.takeIf { zone ->
                abs(candle.low - zone.price) <= proximityTolerance ||
                    (
                        candle.low <= zone.price &&
                            candle.close >= zone.price - proximityTolerance * 0.5
                    )
            }
        }

        fun nearestResistance(candle: Candle): PriceZone? {
            return resistanceCandidates.minByOrNull {
                abs(candle.high - it.price)
            }?.takeIf { zone ->
                abs(candle.high - zone.price) <= proximityTolerance ||
                    (
                        candle.high >= zone.price &&
                            candle.close <= zone.price + proximityTolerance * 0.5
                    )
            }
        }

        fun validBullishRejection(candle: Candle): Boolean {
            val ratio = candle.lowerWickRatio
            val range = candle.totalRange

            if (!ratio.isFinite() || !range.isFinite() || range <= 0.0) {
                return false
            }

            val recovered =
                candle.close >= candle.low + range * 0.55

            val wickDominates =
                candle.lowerWick >= candle.bodySize * 1.05

            return ratio >= 0.30 &&
                recovered &&
                wickDominates
        }

        fun validBearishRejection(candle: Candle): Boolean {
            val ratio = candle.upperWickRatio
            val range = candle.totalRange

            if (!ratio.isFinite() || !range.isFinite() || range <= 0.0) {
                return false
            }

            val rejected =
                candle.close <= candle.low + range * 0.45

            val wickDominates =
                candle.upperWick >= candle.bodySize * 1.05

            return ratio >= 0.30 &&
                rejected &&
                wickDominates
        }

        val bullishCandle = recent
            .filter { validBullishRejection(it) }
            .maxByOrNull { it.lowerWickRatio }

        val bearishCandle = recent
            .filter { validBearishRejection(it) }
            .maxByOrNull { it.upperWickRatio }

        val bestLowerRatio = recent
            .maxOfOrNull { it.lowerWickRatio.coerceIn(0.0, 1.0) }
            ?: 0.0

        val bestUpperRatio = recent
            .maxOfOrNull { it.upperWickRatio.coerceIn(0.0, 1.0) }
            ?: 0.0

        val nearSupport = bullishCandle?.let {
            nearestSupport(it)
        } ?: nearestSupport(cur)

        val nearResistance = bearishCandle?.let {
            nearestResistance(it)
        } ?: nearestResistance(cur)

        val bullishLowerWick = bullishCandle != null
        val bearishUpperWick = bearishCandle != null

        val bullishRatio =
            bullishCandle?.lowerWickRatio ?: 0.0

        val bearishRatio =
            bearishCandle?.upperWickRatio ?: 0.0

        val status = when {
            bullishLowerWick && nearSupport != null ->
                "Bullish rejection at ${nearSupport.strength.label} Support (${(bullishRatio * 100).toInt()}%)"

            bearishUpperWick && nearResistance != null ->
                "Bearish rejection at ${nearResistance.strength.label} Resistance (${(bearishRatio * 100).toInt()}%)"

            bullishLowerWick ->
                "Bullish lower-wick rejection (${(bullishRatio * 100).toInt()}%)"

            bearishUpperWick ->
                "Bearish upper-wick rejection (${(bearishRatio * 100).toInt()}%)"

            bestLowerRatio >= 0.25 ->
                "Lower wick forming (${(bestLowerRatio * 100).toInt()}%)"

            bestUpperRatio >= 0.25 ->
                "Upper wick forming (${(bestUpperRatio * 100).toInt()}%)"

            else ->
                "No decisive wick rejection"
        }

        return WickRejection(
            hasBullishLowerWick = bullishLowerWick,
            hasBearishUpperWick = bearishUpperWick,
            lowerWickRatio = bestLowerRatio,
            upperWickRatio = bestUpperRatio,
            nearSupportZone = nearSupport,
            nearResistanceZone = nearResistance,
            statusSummary = status,
        )
    }

    fun assessBuyerSellerPower(
        candles: List<Candle>,
        wickRejection: WickRejection,
        countdownText: String?,
        lateWindowToggleEnabled: Boolean,
    ): BuyerSellerPowerAssessment {

        if (candles.isEmpty()) {
            return BuyerSellerPowerAssessment(
                buyerPowerPercent = 50,
                sellerPowerPercent = 50,
                isLateWindowActive = false,
                summary = "Neutral buyer/seller balance",
            )
        }

        val secondsRemaining = parseCountdownSeconds(countdownText)

        val inLateWindow =
            lateWindowToggleEnabled &&
                secondsRemaining != null &&
                secondsRemaining in 5..20

        val cur = candles.last()
        val weightMultiplier = if (inLateWindow) 1.45 else 1.0

        var buyerScore = 50.0
        var sellerScore = 50.0

        if (cur.isBullish) {
            buyerScore += (
                cur.bodyRatio * 22.0 +
                    cur.lowerWickRatio * 14.0
                ) * weightMultiplier

            sellerScore +=
                cur.upperWickRatio * 16.0 * weightMultiplier
        } else {
            sellerScore += (
                cur.bodyRatio * 22.0 +
                    cur.upperWickRatio * 14.0
                ) * weightMultiplier

            buyerScore +=
                cur.lowerWickRatio * 16.0 * weightMultiplier
        }

        if (wickRejection.hasBullishLowerWick) {
            buyerScore += 12.0 * weightMultiplier
        }

        if (wickRejection.hasBearishUpperWick) {
            sellerScore += 12.0 * weightMultiplier
        }

        val total = (buyerScore + sellerScore).coerceAtLeast(1.0)

        val buyerPct =
            ((buyerScore / total) * 100.0)
                .toInt()
                .coerceIn(5, 95)

        val sellerPct = 100 - buyerPct

        val windowTag = if (inLateWindow) {
            " [20s–5s Window @ ${secondsRemaining}s]"
        } else {
            ""
        }

        val summary = if (buyerPct >= sellerPct) {
            "Buyers leading ($buyerPct% vs $sellerPct%)$windowTag"
        } else {
            "Sellers leading ($sellerPct% vs $buyerPct%)$windowTag"
        }

        return BuyerSellerPowerAssessment(
            buyerPowerPercent = buyerPct,
            sellerPowerPercent = sellerPct,
            isLateWindowActive = inLateWindow,
            summary = summary,
        )
    }

    private fun parseCountdownSeconds(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null

        val cleaned = raw.trim()

        if (cleaned.contains(":")) {
            val parts = cleaned.split(":")

            if (parts.size != 2) return null

            val mins = parts[0].toIntOrNull() ?: return null
            val secs = parts[1].toIntOrNull() ?: return null

            if (mins < 0 || secs !in 0..59) return null

            return (mins * 60 + secs).takeIf { it <= 3600 }
        }

        return cleaned.toIntOrNull()?.takeIf {
            it in 0..3600
        }
    }

    fun detectTrend(
        candles: List<Candle>,
        ema9: Double,
        prevEma9: Double,
        ema21: Double,
        prevEma21: Double,
        atr: Double,
    ): TrendDirection {

        if (candles.size < 4) {
            return TrendDirection.SIDEWAYS
        }

        if (
            !ema9.isFinite() ||
            !prevEma9.isFinite() ||
            !ema21.isFinite() ||
            !prevEma21.isFinite()
        ) {
            return TrendDirection.SIDEWAYS
        }

        val recent = candles.takeLast(6)
        val currentPrice = recent.last().close

        if (!currentPrice.isFinite()) {
            return TrendDirection.SIDEWAYS
        }

        val safeAtr = if (atr.isFinite() && atr > 0.0) {
            atr
        } else {
            abs(currentPrice) * 0.0008
        }

        val emaSlope21 = ema21 - prevEma21
        val emaSpread = ema9 - ema21
        val minDirectionalSlope = safeAtr * 0.035

        val netMove = recent.last().close - recent.first().open

        val isChoppy =
            abs(netMove) < safeAtr * 0.45 &&
                abs(emaSpread) < safeAtr * 0.18

        if (isChoppy) {
            return TrendDirection.SIDEWAYS
        }

        return when {
            ema9 > ema21 &&
                emaSlope21 > minDirectionalSlope &&
                currentPrice >= ema21 ->
                TrendDirection.BULLISH

            ema9 < ema21 &&
                emaSlope21 < -minDirectionalSlope &&
                currentPrice <= ema21 ->
                TrendDirection.BEARISH

            emaSpread > safeAtr * 0.15 &&
                ema9 > prevEma9 ->
                TrendDirection.BULLISH

            emaSpread < -safeAtr * 0.15 &&
                ema9 < prevEma9 ->
                TrendDirection.BEARISH

            else ->
                TrendDirection.SIDEWAYS
        }
    }
}
