package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Scores independent market-structure evidence and rewards agreement between
 * swing structure, swing pivots, S/R, fair-value gaps and order blocks.
 * This is a rule-strength contribution, not a win-probability estimate.
 */
class MarketConfluenceAnalyzer {
    fun analyze(
        candles: List<Candle>,
        levels: PriceLevelSnapshot,
        swings: SwingStructureSnapshot,
        zones: List<SmartMoneyZone>
    ): MarketConfluenceSnapshot {
        val current = candles.lastOrNull() ?: return MarketConfluenceSnapshot()
        val recent = candles.takeLast(20).map { it.range }.filter { it.isFinite() && it > 0.0 }.sorted()
        val typicalRange = recent.getOrNull(recent.size / 2) ?: current.range
        val nearDistance = max(typicalRange * 0.35, 1e-9)
        var bull = 0
        var bear = 0
        val bullEvidence = mutableListOf<String>()
        val bearEvidence = mutableListOf<String>()

        val marks = (swings.regularSwingHighs + swings.regularSwingLows +
            listOfNotNull(swings.extremeSwingHigh, swings.extremeSwingLow))
            .distinctBy { "${it.kind}:${it.candleIndex}" }
            .sortedBy { it.candleIndex }
        val highs = marks.filter { it.kind == "SH" || it.kind == "ESH" }
        val lows = marks.filter { it.kind == "SL" || it.kind == "ESL" }
        val latestHighContext = highs.lastOrNull()?.structure
        val latestLowContext = lows.lastOrNull()?.structure

        if (latestHighContext == "HH" && latestLowContext == "HL") {
            bull += 10
            bullEvidence += "Swing structure HH + HL (+10)"
        } else if (latestHighContext == "LH" && latestLowContext == "LL") {
            bear += 10
            bearEvidence += "Swing structure LH + LL (+10)"
        }

        val nearbySwingLow = lows.any { mark ->
            abs(current.close - mark.price) <= nearDistance ||
                (current.low <= mark.price + nearDistance * 0.15 && current.high >= mark.price)
        }
        val nearbySwingHigh = highs.any { mark ->
            abs(current.close - mark.price) <= nearDistance ||
                (current.high >= mark.price - nearDistance * 0.15 && current.low <= mark.price)
        }
        if (nearbySwingLow && current.bullish && current.closeLocation >= 0.58) {
            bull += 8
            bullEvidence += "Bullish response near confirmed swing low (+8)"
        }
        if (nearbySwingHigh && current.bearish && current.closeLocation <= 0.42) {
            bear += 8
            bearEvidence += "Bearish response near confirmed swing high (+8)"
        }

        if (levels.supportRejection) {
            bull += 10
            bullEvidence += "Confirmed support rejection (+10)"
        } else if (levels.supportNear && current.bullish && current.closeLocation >= 0.62) {
            bull += 4
            bullEvidence += "Bullish close near support (+4)"
        }
        if (levels.resistanceRejection) {
            bear += 10
            bearEvidence += "Confirmed resistance rejection (+10)"
        } else if (levels.resistanceNear && current.bearish && current.closeLocation <= 0.38) {
            bear += 4
            bearEvidence += "Bearish close near resistance (+4)"
        }

        fun overlapsOrNear(zone: SmartMoneyZone): Boolean {
            val zoneLow = min(zone.bottomPrice, zone.topPrice)
            val zoneHigh = max(zone.bottomPrice, zone.topPrice)
            val candleTouches = current.high >= zoneLow && current.low <= zoneHigh
            val closeNear = current.close in zoneLow..zoneHigh ||
                abs(current.close - zoneLow) <= nearDistance ||
                abs(current.close - zoneHigh) <= nearDistance
            return candleTouches || closeNear
        }

        val activeZones = zones.filter { zone ->
            (zone.kind == "FVG" && zone.status == "OPEN" ||
                zone.kind == "OB" && zone.status == "FRESH") &&
                zone.topPrice.isFinite() && zone.bottomPrice.isFinite() &&
                zone.topPrice > zone.bottomPrice && overlapsOrNear(zone)
        }
        val bullishFvg = activeZones.any { it.kind == "FVG" && it.direction == "BULLISH" }
        val bearishFvg = activeZones.any { it.kind == "FVG" && it.direction == "BEARISH" }
        val bullishOb = activeZones.any { it.kind == "OB" && it.direction == "BULLISH" }
        val bearishOb = activeZones.any { it.kind == "OB" && it.direction == "BEARISH" }

        if (bullishFvg && current.bullish) {
            bull += 8
            bullEvidence += "Bullish active FVG confluence (+8)"
        }
        if (bearishFvg && current.bearish) {
            bear += 8
            bearEvidence += "Bearish active FVG confluence (+8)"
        }
        if (bullishOb && current.bullish) {
            bull += 10
            bullEvidence += "Bullish active order-block confluence (+10)"
        }
        if (bearishOb && current.bearish) {
            bear += 10
            bearEvidence += "Bearish active order-block confluence (+10)"
        }

        // Bonus is granted only when distinct evidence categories agree.
        if (bullEvidence.size >= 2) {
            bull += 6
            bullEvidence += "Multi-factor bullish confluence bonus (+6)"
        }
        if (bearEvidence.size >= 2) {
            bear += 6
            bearEvidence += "Multi-factor bearish confluence bonus (+6)"
        }

        bull = bull.coerceAtMost(42)
        bear = bear.coerceAtMost(42)
        val summary = "Confluence BUY $bull/42 • SELL $bear/42"
        return MarketConfluenceSnapshot(
            bullishScore = bull,
            bearishScore = bear,
            bullishEvidence = bullEvidence,
            bearishEvidence = bearEvidence,
            summary = summary
        )
    }
}

data class MarketConfluenceSnapshot(
    val bullishScore: Int = 0,
    val bearishScore: Int = 0,
    val bullishEvidence: List<String> = emptyList(),
    val bearishEvidence: List<String> = emptyList(),
    val summary: String = "Confluence BUY 0/42 • SELL 0/42"
)
