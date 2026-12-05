package com.priceaction.ai.capture

import kotlin.math.abs
import kotlin.math.max

internal data class AxisCalibration(val topPrice:Double,val bottomPrice:Double,val tickCount:Int,val fitError:Double)

/**
 * Fits a linear price-to-pixel mapping from multiple OCR ticks.
 * Rejects too few, non-monotonic, duplicate or badly spaced OCR labels.
 */
internal object PriceAxisCalibrationMapper {
    fun fit(ticks:List<PriceAxisTick>, axisTop:Int, axisBottom:Int):AxisCalibration? {
        if(axisBottom-axisTop<50 || ticks.size<3)return null
        val points=ticks.distinctBy{it.centerY}.sortedBy{it.centerY}
        if(points.size<3)return null
        if(points.any{!it.price.isFinite() || it.price<=0.0 || it.centerY !in axisTop..axisBottom})return null
        val dy=points.zipWithNext{a,b->b.centerY-a.centerY}
        if(dy.any{it<5})return null
        val dp=points.zipWithNext{a,b->a.price-b.price}
        if(dp.any{it<=0.0})return null

        val medianStep=dp.sorted()[dp.size/2]
        if(medianStep<=0.0 || dp.any{abs(it-medianStep)>medianStep*0.35})return null

        val meanY=points.map{it.centerY.toDouble()}.average()
        val meanP=points.map{it.price}.average()
        var covariance=0.0
        var varianceY=0.0
        for(p in points){
            val y=p.centerY-meanY
            covariance+=y*(p.price-meanP)
            varianceY+=y*y
        }
        if(varianceY<=0.0)return null
        val slope=covariance/varianceY
        if(slope>=0.0)return null
        val intercept=meanP-slope*meanY
        val residual=points.map{abs(it.price-(intercept+slope*it.centerY))}.average()
        val scale=medianStep.coerceAtLeast(1e-12)
        val fitError=residual/scale
        if(fitError>0.20)return null

        val top=intercept+slope*axisTop
        val bottom=intercept+slope*axisBottom
        if(!top.isFinite() || !bottom.isFinite() || top<=bottom || bottom<=0.0)return null
        return AxisCalibration(top,bottom,points.size,fitError)
    }
}
