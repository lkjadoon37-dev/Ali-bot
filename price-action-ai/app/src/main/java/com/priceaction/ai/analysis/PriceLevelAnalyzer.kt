package com.priceaction.ai.analysis
import com.priceaction.ai.Candle
import kotlin.math.abs
import kotlin.math.max

/** Repeated swing zones from closed candles. Proximity alone never creates a trade. */
class PriceLevelAnalyzer {
    private data class Pivot(val index:Int,val price:Double,val rejected:Boolean)
    private data class Zone(val price:Double,val touches:Int,val rejections:Int,val strength:Int,val lower:Double,val upper:Double)
    fun analyze(input:List<Candle>):PriceLevelSnapshot {
        val candles=input.takeLast(120)
        if(candles.size<8)return PriceLevelSnapshot()
        val current=candles.last()
        val avgRange=candles.takeLast(20).map{it.range}.average().coerceAtLeast(1e-9)
        val tolerance=max(avgRange*0.22,abs(current.close)*0.00001)
        val highs=mutableListOf<Pivot>();val lows=mutableListOf<Pivot>()
        for(i in 2 until candles.lastIndex-1){
            val c=candles[i];val left=candles.subList(i-2,i);val right=candles.subList(i+1,i+3)
            if(c.high>=left.maxOf{it.high}&&c.high>right.maxOf{it.high})highs+=Pivot(i,c.high,c.upperWick>=c.body*0.35&&c.closeLocation<=0.45)
            if(c.low<=left.minOf{it.low}&&c.low<right.minOf{it.low})lows+=Pivot(i,c.low,c.lowerWick>=c.body*0.35&&c.closeLocation>=0.55)
        }
        fun zones(points:List<Pivot>):List<Zone>{
            val clusters=mutableListOf<MutableList<Pivot>>()
            for(p in points.sortedBy{it.price}){
                val last=clusters.lastOrNull()
                if(last!=null&&abs(p.price-last.map{it.price}.average())<=tolerance)last+=p else clusters+=mutableListOf(p)
            }
            return clusters.mapNotNull{cluster->
                val u=cluster.distinctBy{it.index};if(u.size<2)return@mapNotNull null
                val price=u.map{it.price}.average();val touches=u.size;val rejects=u.count{it.rejected}
                val freshness=(u.maxOf{it.index}.toDouble()/(candles.size-1)*15.0).toInt()
                val strength=(touches*11+rejects*14+freshness).coerceIn(0,100)
                Zone(price,touches,rejects,strength,price-tolerance*0.55,price+tolerance*0.55)
            }
        }
        val support=zones(lows).filter{it.price<=current.close+tolerance}.maxByOrNull{it.price}
        val resistance=zones(highs).filter{it.price>=current.close-tolerance}.minByOrNull{it.price}
        val nearDistance=avgRange*0.85
        val sNear=support!=null&&((current.close>=support.price-tolerance&&current.close-support.price<=nearDistance)||(current.low<=support.upper+tolerance*0.20&&current.close>=support.lower-tolerance))
        val rNear=resistance!=null&&((current.close<=resistance.price+tolerance&&resistance.price-current.close<=nearDistance)||(current.high>=resistance.lower-tolerance*0.20&&current.close<=resistance.upper+tolerance))
        val sReject=support!=null&&support.touches>=3&&support.rejections>=2&&support.strength>=55&&current.low<=support.upper+tolerance*0.20&&current.close>support.price+tolerance*0.12&&current.bullish&&current.closeLocation>=0.62&&current.lowerWick>=current.body*0.25
        val rReject=resistance!=null&&resistance.touches>=3&&resistance.rejections>=2&&resistance.strength>=55&&current.high>=resistance.lower-tolerance*0.20&&current.close<resistance.price-tolerance*0.12&&current.bearish&&current.closeLocation<=0.38&&current.upperWick>=current.body*0.25
        val prev=candles.getOrNull(candles.lastIndex-1)
        val sBreak=support!=null&&prev!=null&&prev.close<support.lower&&current.close<support.lower
        val rBreak=resistance!=null&&prev!=null&&prev.close>resistance.upper&&current.close>resistance.upper
        val warning=when{
            support!=null&&support.touches>=3&&support.rejections>=2&&support.strength>=55&&sNear&&sReject->"STRONG SUPPORT REJECTION • POSSIBLE CALL"
            resistance!=null&&resistance.touches>=3&&resistance.rejections>=2&&resistance.strength>=55&&rNear&&rReject->"STRONG RESISTANCE REJECTION • POSSIBLE PUT"
            support!=null&&support.strength>=55&&sNear&&!sBreak->"STRONG SUPPORT NEAR • WAIT FOR REJECTION OR TWO-CANDLE BREAK"
            resistance!=null&&resistance.strength>=55&&rNear&&!rBreak->"STRONG RESISTANCE NEAR • WAIT FOR REJECTION OR TWO-CANDLE BREAK"
            sBreak->"SUPPORT BROKEN • TWO CLOSED CANDLES"
            rBreak->"RESISTANCE BROKEN • TWO CLOSED CANDLES"
            else->"NO STRONG LEVEL NEAR CURRENT PRICE"
        }
        return PriceLevelSnapshot(support?.price,resistance?.price,support?.strength?:0,resistance?.strength?:0,support?.touches?:0,resistance?.touches?:0,sNear&&(support?.strength?:0)>=40,rNear&&(resistance?.strength?:0)>=40,sReject,rReject,sBreak,rBreak,warning)
    }
}
data class PriceLevelSnapshot(
    val supportPrice:Double?=null,val resistancePrice:Double?=null,
    val supportStrength:Int=0,val resistanceStrength:Int=0,
    val supportTouches:Int=0,val resistanceTouches:Int=0,
    val supportNear:Boolean=false,val resistanceNear:Boolean=false,
    val supportRejection:Boolean=false,val resistanceRejection:Boolean=false,
    val supportBreakConfirmed:Boolean=false,val resistanceBreakConfirmed:Boolean=false,
    val warning:String="NOT ENOUGH CANDLES"
)

// Build-trigger marker: source and unit tests are validated by the Price Action AI APK workflow.
