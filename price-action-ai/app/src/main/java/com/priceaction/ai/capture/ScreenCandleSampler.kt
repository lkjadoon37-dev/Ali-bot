package com.priceaction.ai.capture
import android.graphics.Bitmap
import com.priceaction.ai.Candle
import kotlin.math.max
import kotlin.math.min
class ScreenCandleSampler(private val leftFraction:Float=0.04f,private val rightFraction:Float=0.82f,private val topFraction:Float=0.14f,private val bottomFraction:Float=0.78f) {
 var diagnostics:String = "Scanner starting"
  private set
 fun sample(bitmap:Bitmap):List<Candle>{
  val left=(bitmap.width*leftFraction).toInt().coerceIn(0,bitmap.width-1); val right=(bitmap.width*rightFraction).toInt().coerceIn(left+1,bitmap.width)
  val top=(bitmap.height*topFraction).toInt().coerceIn(0,bitmap.height-1); val bottom=(bitmap.height*bottomFraction).toInt().coerceIn(top+1,bitmap.height)
  val hits=IntArray(right-left); val minY=IntArray(right-left){bottom}; val maxY=IntArray(right-left){top}; val green=IntArray(right-left); val red=IntArray(right-left)
  for(x in left until right step 2){val i=x-left; for(y in top until bottom step 2){val c=bitmap.getPixel(x,y);val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c)
   val gr=g>r*1.22&&g>b*1.12&&g>75;val rd=r>g*1.28&&r>b*1.18&&r>85
   if(gr||rd){hits[i]++;minY[i]=min(minY[i],y);maxY[i]=max(maxY[i],y);if(gr)green[i]++ else red[i]++}
  }}
  val active=hits.indices.filter{hits[it]>=2}
  val greenPixels=green.sum();val redPixels=red.sum()
  if(active.isEmpty()){
   diagnostics="Screen ${bitmap.width}x${bitmap.height} | ROI x:${left}-${right} y:${top}-${bottom} | green:$greenPixels red:$redPixels | active columns:0 | candles:0"
   return emptyList()
  }
  // Split at narrow candle gaps and at red/green changes. The old 8px gap
  // threshold merged adjacent M1 candles into one false OHLC bar.
  val groups=mutableListOf<List<Int>>()
  var currentGroup=mutableListOf<Int>()
  for(v in active){
   val prev=currentGroup.lastOrNull()
   if(prev!=null){
    // Columns are sampled every 2 screen pixels. A difference of 2 is
    // contiguous; split only when a real gap exists. Do not split on colour:
    // anti-aliased candle edges can briefly change their dominant colour.
    if(v-prev>2){groups+=currentGroup.toList();currentGroup=mutableListOf()}
   }
   currentGroup+=v
  }
  if(currentGroup.isNotEmpty())groups+=currentGroup.toList()
  var rejectedGroups=0
  val chartHeight=(bottom-top).toDouble()
  return groups.mapNotNull{xs->
   // A single sampled column cannot reliably distinguish a candle body from its wick.
   if(xs.size<2){rejectedGroups++;return@mapNotNull null}
   val hi=xs.minOf{minY[it]};val lo=xs.maxOf{maxY[it]}
   if(lo-hi<4){rejectedGroups++;return@mapNotNull null}
   val isBull=xs.sumOf{green[it]}>=xs.sumOf{red[it]}
   val bodyRows=mutableListOf<Int>();val xStart=left+xs.first();val xEnd=left+xs.last()
   for(y in hi..lo step 2){var colored=0;for(x in xStart..xEnd step 2){val c=bitmap.getPixel(x,y);val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c)
    if((g>r*1.22&&g>b*1.12&&g>75)||(r>g*1.28&&r>b*1.18&&r>85))colored++
   };if(colored>=max(2,(xs.size*0.30).toInt()))bodyRows+=y}
   val bodyTop=bodyRows.minOrNull()?:hi;val bodyBottom=bodyRows.maxOrNull()?:lo
   val openY=if(isBull)bodyBottom else bodyTop;val closeY=if(isBull)bodyTop else bodyBottom
   fun price(y:Int)=2.0-(y-top)/chartHeight
   val h=price(hi);val l=price(lo);val o=price(openY);val c=price(closeY)
   runCatching{Candle(o,max(h,max(o,c)),min(l,min(o,c)),c)}.getOrNull()
  }.takeLast(80).also{result->
   diagnostics="Screen ${bitmap.width}x${bitmap.height} | ROI x:${left}-${right} y:${top}-${bottom} | green:$greenPixels red:$redPixels | active columns:${active.size} | groups:${groups.size} | rejected:$rejectedGroups | candles:${result.size}"
  }
 }
}
