package com.priceaction.ai.capture

import com.priceaction.ai.Candle
import kotlin.math.abs

internal data class CandleQualityResult(val valid:Boolean,val reason:String)

/** Rejects incomplete or obviously corrupted pixel-derived candle batches before signal scoring. */
internal class CandleDataQualityGate {
    fun validate(candles:List<Candle>):CandleQualityResult {
        if(candles.size<8)return CandleQualityResult(false,"Need at least 8 readable candles; found ${candles.size}")
        if(candles.any { !it.open.isFinite() || !it.high.isFinite() || !it.low.isFinite() || !it.close.isFinite() }) {
            return CandleQualityResult(false,"Non-finite OHLC value detected")
        }
        if(candles.any { it.high<maxOf(it.open,it.close) || it.low>minOf(it.open,it.close) || it.high<=it.low }) {
            return CandleQualityResult(false,"Invalid candle OHLC geometry detected")
        }
        val ranges=candles.map{it.range}.sorted()
        val median=ranges[ranges.size/2].coerceAtLeast(1e-9)
        val extreme=candles.count{it.range>median*10.0}
        if(extreme>maxOf(1,candles.size/4))return CandleQualityResult(false,"Too many abnormal candle ranges")
        val repeated=candles.zipWithNext().count{(a,b)->
            abs(a.open-b.open)<1e-10 && abs(a.high-b.high)<1e-10 &&
                abs(a.low-b.low)<1e-10 && abs(a.close-b.close)<1e-10
        }
        if(repeated>=candles.size/2)return CandleQualityResult(false,"Repeated candle pixels; chart may be obscured or frozen")
        return CandleQualityResult(true,"OK")
    }
}
