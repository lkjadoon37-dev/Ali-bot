package com.priceaction.ai.capture
import android.graphics.Bitmap
import com.priceaction.ai.Candle
import kotlin.math.max
import kotlin.math.min
class ScreenCandleSampler(private val leftFraction:Float=0.04f,private val rightFraction:Float=0.82f,private val topFraction:Float=0.14f,private val bottomFraction:Float=0.78f) {
 fun sample(bitmap:Bitmap):List<Candle>{
  val left=(bitmap.width*leftFraction).toInt().coerceIn(0,bitmap.width-1); val right=(bitmap.width*rightFraction).toInt().coerceIn(left+1,bitmap.width)
  val top=(bitmap.height*topFraction).toInt().coerceIn(0,bitmap.height-1); val bottom=(bitmap.height*bottomFraction).toInt().coerceIn(top+1,bitmap.height)
  val hits=IntArray(right-left); val minY=IntArray(right-left){bottom}; val maxY=IntArray(right-left){top}; val green=IntArray(right-left); val red=IntArray(right-left)
  for(x in left until right step 2){val i=x-left; for(y in top until bottom step 2){val c=bitmap.getPixel(x,y);val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c)
   val gr=g>r*1.22&&g>b*1.12&&g>75;val rd=r>g*1.28&&r>b*1.18&&r>85
   if(gr||rd){hits[i]++;minY[i]=min(minY[i],y);maxY[i]=max(maxY[i],y);if(gr)green[i]++ else red[i]++}
  }}
  val active=hits.indices.filter{hits[it]>=2};if(active.isEmpty())return emptyList()
  val groups=mutableListOf<IntRange>();var start=active.first();var last=start
  for(v in active.drop(1)){if(v-last>4){groups+=start..last;start=v};last=v};groups+=start..last
  val chartHeight=(bottom-top).toDouble()
  return groups.mapNotNull{group->
   val xs=group.filter{hits[it]>=2};if(xs.isEmpty())return@mapNotNull null
   val hi=xs.minOf{minY[it]};val lo=xs.maxOf{maxY[it]};if(lo-hi<4)return@mapNotNull null
   val isBull=xs.sumOf{green[it]}>=xs.sumOf{red[it]}
   val bodyRows=mutableListOf<Int>();val xStart=left+xs.first();val xEnd=left+xs.last()
   for(y in hi..lo step 2){var colored=0;for(x in xStart..xEnd step 2){val c=bitmap.getPixel(x,y);val r=android.graphics.Color.red(c);val g=android.graphics.Color.green(c);val b=android.graphics.Color.blue(c)
    if((g>r*1.22&&g>b*1.12&&g>75)||(r>g*1.28&&r>b*1.18&&r>85))colored++
   };if(colored>=max(2,(xs.size*0.30).toInt()))bodyRows+=y}
   if(bodyRows.isEmpty())return@mapNotNull null
   val bodyTop=bodyRows.minOrNull()!!;val bodyBottom=bodyRows.maxOrNull()!!
   val openY=if(isBull)bodyBottom else bodyTop;val closeY=if(isBull)bodyTop else bodyBottom
   fun price(y:Int)=2.0-(y-top)/chartHeight
   val h=price(hi);val l=price(lo);val o=price(openY);val c=price(closeY)
   runCatching{Candle(o,max(h,max(o,c)),min(l,min(o,c)),c)}.getOrNull()
  }.takeLast(80)
 }
}
