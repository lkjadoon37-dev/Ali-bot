package com.priceaction.ai.analysis
import com.priceaction.ai.Candle

data class PriceScaleCalibration(val topPrice:Double,val bottomPrice:Double,val roundStep:Double) {
    val isValid:Boolean get() = topPrice > bottomPrice && bottomPrice > 0.0 && roundStep > 0.0
    fun toRealPrice(c:Candle):Candle {
        require(isValid)
        fun map(v:Double)=bottomPrice+(v-1.0)*(topPrice-bottomPrice)
        val o=map(c.open); val h=map(c.high); val l=map(c.low); val close=map(c.close)
        return Candle(o,maxOf(h,o,close),minOf(l,o,close),close,c.startTimeMillis)
    }
}
