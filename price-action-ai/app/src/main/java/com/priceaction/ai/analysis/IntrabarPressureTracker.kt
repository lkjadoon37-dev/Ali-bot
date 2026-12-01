package com.priceaction.ai.analysis
import com.priceaction.ai.Candle
import kotlin.math.abs

data class IntrabarPressureSnapshot(val upwardMoves:Int,val downwardMoves:Int,val totalUpDistance:Double,val totalDownDistance:Double,val updates:Int){
 val totalMoves:Int get()=upwardMoves+downwardMoves
 val upRatio:Double get()=if(totalMoves==0)0.5 else upwardMoves.toDouble()/totalMoves
 val downRatio:Double get()=if(totalMoves==0)0.5 else downwardMoves.toDouble()/totalMoves
}
class IntrabarPressureTracker {
 private var lastClose:Double?=null;private var up=0;private var down=0;private var upDistance=0.0;private var downDistance=0.0;private var updates=0
 fun update(candle:Candle){val previous=lastClose;if(previous!=null){val delta=candle.close-previous;if(delta>1e-7){up++;upDistance+=abs(delta)}else if(delta< -1e-7){down++;downDistance+=abs(delta)}};lastClose=candle.close;updates++}
 fun snapshot()=IntrabarPressureSnapshot(up,down,upDistance,downDistance,updates)
 fun reset(){lastClose=null;up=0;down=0;upDistance=0.0;downDistance=0.0;updates=0}
}
