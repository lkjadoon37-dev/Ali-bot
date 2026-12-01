package com.priceaction.ai.capture

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.LatinTextRecognizerOptions

internal data class PriceAxisTick(val price:Double,val centerY:Int)

/** On-device OCR for numeric labels on the right-hand price axis. */
internal class PriceAxisOcr {
    private val recognizer=TextRecognition.getClient(LatinTextRecognizerOptions.DEFAULT_OPTIONS)
    private val pricePattern=Regex("(?<![0-9])([0-9]{1,6}[.,][0-9]{3,8})(?![0-9])")

    fun read(axisBitmap:Bitmap,onResult:(List<PriceAxisTick>)->Unit) {
        val image=InputImage.fromBitmap(axisBitmap,0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val ticks=result.textBlocks.flatMap{it.lines}.mapNotNull{line->
                    val match=pricePattern.find(line.text.replace(' ',''))
                    val box:Rect?=line.boundingBox
                    val value=match?.groupValues?.getOrNull(1)?.replace(',','.')?.toDoubleOrNull()
                    if(value!=null && box!=null) PriceAxisTick(value,box.centerY()) else null
                }.distinctBy{it.price to it.centerY}.sortedBy{it.centerY}
                onResult(ticks)
            }
            .addOnFailureListener { onResult(emptyList()) }
            .addOnCompleteListener { if(!axisBitmap.isRecycled) axisBitmap.recycle() }
    }

    fun close(){recognizer.close()}
}
