package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/** Price-only context analysis: confirmed swing levels, retests, trendlines and candle confirmation. */
internal class PriceActionContextAnalyzer {
    private data class SwingLevel(
        val price: Double,
        val isSupport: Boolean,
        val reaction: Double
    )

    fun analyze(current: Candle, previous: List<Candle>): ContextResult {
        if (previous.size < 5) return ContextResult()
        val all = previous.takeLast(24) + current
        val avg = previous.takeLast(8).map { it.range }.average().coerceAtLeast(1e-9)
        val tolerance = max(avg * 0.18, current.range * 0.08)
        val minimumReaction = max(avg * 0.70, tolerance * 2.0)
        val out = ContextResult()

        // S/R candidates must be confirmed 2-left / 2-right swing pivots,
        // followed by a meaningful directional move. Touches alone never qualify.
        val confirmed = mutableListOf<SwingLevel>()
        for (i in 2 until all.size - 2) {
            val pivot = all[i]
            val left = all.subList(i - 2, i)
            val right = all.subList(i + 1, i + 3)
            val swingHigh = pivot.high > left.maxOf { it.high } &&
                pivot.high > right.maxOf { it.high }
            val swingLow = pivot.low < left.minOf { it.low } &&
                pivot.low < right.minOf { it.low }
            if (!swingHigh && !swingLow) continue

            val reactionEnd = minOf(all.lastIndex, i + 3)
            val reactionCandles = all.subList(i + 1, reactionEnd + 1)
            if (reactionCandles.size < 2) continue

            if (swingLow) {
                val rise = reactionCandles.maxOf { it.close } - pivot.low
                val laterCloses = all.drop(i + 4).map { it.close }
                val broken = laterCloses.any { it < pivot.low - tolerance }
                if (rise >= minimumReaction && !broken) {
                    confirmed += SwingLevel(pivot.low, true, rise)
                }
            }
            if (swingHigh) {
                val fall = pivot.high - reactionCandles.minOf { it.close }
                val laterCloses = all.drop(i + 4).map { it.close }
                val broken = laterCloses.any { it > pivot.high + tolerance }
                if (fall >= minimumReaction && !broken) {
                    confirmed += SwingLevel(pivot.high, false, fall)
                }
            }
        }

        // Pick only the nearest valid swing level on the correct side of price.
        // This prevents ordinary middle-of-range touches becoming S/R.
        val support = confirmed.filter {
            it.isSupport && it.price <= current.close + tolerance
        }.maxByOrNull { it.price }
        val resistance = confirmed.filter {
            !it.isSupport && it.price >= current.close - tolerance
        }.minByOrNull { it.price }

        if (support != null &&
            current.low <= support.price + tolerance &&
            current.close > support.price + tolerance * 0.25 &&
            current.closeLocation >= 0.58
        ) {
            out.bull += 14
            out.reasons += "Price rejected a confirmed swing-low support"
        }
        if (resistance != null &&
            current.high >= resistance.price - tolerance &&
            current.close < resistance.price - tolerance * 0.25 &&
            current.closeLocation <= 0.42
        ) {
            out.bear += 14
            out.reasons += "Price rejected a confirmed swing-high resistance"
        }

        // Keep broken-level retests directional: a prior support break can act as
        // resistance, and a prior resistance break can act as support, but never
        // keep the broken level active on its old side.
        val brokenSupport = findRecentlyBrokenSwing(all, tolerance, avg, wantSupport = true)
        if (brokenSupport != null &&
            current.high >= brokenSupport - tolerance &&
            current.close < brokenSupport &&
            current.closeLocation <= 0.40
        ) {
            out.bear += 16
            out.reasons += "Broken swing support retested as resistance"
        }
        val brokenResistance = findRecentlyBrokenSwing(all, tolerance, avg, wantSupport = false)
        if (brokenResistance != null &&
            current.low <= brokenResistance + tolerance &&
            current.close > brokenResistance &&
            current.closeLocation >= 0.60
        ) {
            out.bull += 16
            out.reasons += "Broken swing resistance retested as support"
        }

        val lowPivots=pivots(all,false).takeLast(2)
        if (lowPivots.size==2 && current.bullish) {
            val line=project(lowPivots[0],lowPivots[1],all.lastIndex)
            if (line!=null && abs(current.low-line)<=tolerance && current.closeLocation>=.60) {
                out.bull+=10; out.reasons+="Bullish reaction near a swing trendline"
            }
        }
        val highPivots=pivots(all,true).takeLast(2)
        if (highPivots.size==2 && current.bearish) {
            val line=project(highPivots[0],highPivots[1],all.lastIndex)
            if (line!=null && abs(current.high-line)<=tolerance && current.closeLocation<=.40) {
                out.bear+=10; out.reasons+="Bearish reaction near a swing trendline"
            }
        }
        if (previous.size>=8) {
            val compact=previous.takeLast(3)
            val base=previous.dropLast(3).takeLast(5).map{it.range}.average()
            if (compact.map{it.range}.average()<base*.72) {
                val top=compact.maxOf{it.high}; val bottom=compact.minOf{it.low}
                if (current.close>top && current.bullish) { out.bull+=14; out.reasons+="Bullish breakout from a tight candle cluster" }
                if (current.close<bottom && current.bearish) { out.bear+=14; out.reasons+="Bearish breakout from a tight candle cluster" }
            }
        }
        val prior=previous.last()
        if (current.bullish && prior.bullish && current.closeLocation>=.65 && current.close>prior.close) {
            out.bull+=8; out.reasons+="Bullish reaction confirmed by consecutive closes"
        }
        if (current.bearish && prior.bearish && current.closeLocation<=.35 && current.close<prior.close) {
            out.bear+=8; out.reasons+="Bearish reaction confirmed by consecutive closes"
        }
        return out
    }

    private fun findRecentlyBrokenSwing(
        candles: List<Candle>,
        tolerance: Double,
        averageRange: Double,
        wantSupport: Boolean
    ): Double? {
        val minimumReaction = max(averageRange * 0.70, tolerance * 2.0)
        val candidates = mutableListOf<Double>()
        for (i in 2 until candles.size - 2) {
            val p = candles[i]
            val left = candles.subList(i - 2, i)
            val right = candles.subList(i + 1, i + 3)
            val pivot = if (wantSupport) {
                p.low < left.minOf { it.low } && p.low < right.minOf { it.low }
            } else {
                p.high > left.maxOf { it.high } && p.high > right.maxOf { it.high }
            }
            if (!pivot) continue
            val reaction = candles.subList(i + 1, minOf(candles.size, i + 4))
            if (reaction.size < 2) continue
            val distance = if (wantSupport) reaction.maxOf { it.close } - p.low
                else p.high - reaction.minOf { it.close }
            if (distance < minimumReaction) continue
            val later = candles.drop(i + 4)
            val wasBroken = if (wantSupport) later.any { it.close < p.low - tolerance }
                else later.any { it.close > p.high + tolerance }
            if (wasBroken) candidates += if (wantSupport) p.low else p.high
        }
        return if (wantSupport) candidates.maxOrNull() else candidates.minOrNull()
    }

    private fun pivots(c:List<Candle>,high:Boolean):List<Pair<Int,Double>> {
        val out=mutableListOf<Pair<Int,Double>>()
        for(i in 1 until c.lastIndex) {
            val a=if(high)c[i-1].high else c[i-1].low
            val b=if(high)c[i].high else c[i].low
            val d=if(high)c[i+1].high else c[i+1].low
            if(if(high)b>=a&&b>=d else b<=a&&b<=d)out+=i to b
        }
        return out
    }
    private fun project(a:Pair<Int,Double>,b:Pair<Int,Double>,x:Int):Double? {
        val dx=b.first-a.first
        return if(dx==0)null else a.second+(b.second-a.second)*(x-a.first).toDouble()/dx
    }
}
internal data class ContextResult(var bull:Double=0.0,var bear:Double=0.0,val reasons:MutableList<String> = mutableListOf())
