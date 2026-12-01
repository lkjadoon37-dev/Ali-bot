package com.priceaction.ai.analysis

import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/** Price-only context analysis: horizontal levels, retests, trendlines, clusters and confirmation. */
internal class PriceActionContextAnalyzer {
    fun analyze(current: Candle, previous: List<Candle>): ContextResult {
        if (previous.size < 5) return ContextResult()
        val all = previous.takeLast(20) + current
        val avg = previous.takeLast(8).map { it.range }.average().coerceAtLeast(1e-9)
        val tolerance = max(avg * 0.18, current.range * 0.08)
        val out = ContextResult()
        val highs = mutableListOf<Double>()
        val lows = mutableListOf<Double>()
        for (i in 1 until all.lastIndex) {
            val a=all[i-1]; val b=all[i]; val c=all[i+1]
            if (b.high >= a.high && b.high >= c.high) highs += b.high
            if (b.low <= a.low && b.low <= c.low) lows += b.low
        }
        val resistance=clusterCenter(highs,tolerance)
        val support=clusterCenter(lows,tolerance)
        if (support!=null && current.low<=support+tolerance && current.close>support+tolerance*.25 && current.closeLocation>=.58) {
            out.bull+=14; out.reasons+="Price rejected a repeated support level"
        }
        if (resistance!=null && current.high>=resistance-tolerance && current.close<resistance-tolerance*.25 && current.closeLocation<=.42) {
            out.bear+=14; out.reasons+="Price rejected a repeated resistance level"
        }
        if (support!=null && previous.last().close<support-tolerance && current.low<=support+tolerance && current.close>support && current.closeLocation>=.60) {
            out.bull+=16; out.reasons+="Bullish retest and reclaim of a broken level"
        }
        if (resistance!=null && previous.last().close>resistance+tolerance && current.high>=resistance-tolerance && current.close<resistance && current.closeLocation<=.40) {
            out.bear+=16; out.reasons+="Bearish retest and rejection of a broken level"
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
    private fun clusterCenter(values:List<Double>,tol:Double):Double? {
        if(values.size<2)return null
        return values.map{v->values.filter{abs(it-v)<=tol}.takeIf{it.size>=2}?.average()}
            .filterNotNull().maxByOrNull{center->values.count{abs(it-center)<=tol}}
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
