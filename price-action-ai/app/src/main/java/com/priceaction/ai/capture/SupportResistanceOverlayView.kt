package com.priceaction.ai.capture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.PriceScaleCalibration

/**
 * Transparent S&R-only overlay. Uses the same OCR tick mapping and plot rectangle
 * as candle calibration; it never draws over the price-axis column or screen chrome.
 */
internal class SupportResistanceOverlayView(context: Context) : View(context) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 25f
        style = Paint.Style.FILL
        isFakeBoldText = true
    }
    private var snapshot = PriceLevelSnapshot()
    private var calibration: PriceScaleCalibration? = null
    private var bounds: ScreenPlotBounds? = null

    fun update(levels: PriceLevelSnapshot, scale: PriceScaleCalibration?, plot: ScreenPlotBounds?) {
        snapshot = levels
        calibration = scale
        bounds = plot
        invalidate()
    }

    fun clear() {
        snapshot = PriceLevelSnapshot()
        calibration = null
        bounds = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = calibration?.takeIf { it.isValid } ?: return
        val plot = bounds?.takeIf { it.isValid } ?: return
        val left = plot.left.toFloat().coerceIn(0f, width.toFloat())
        val right = plot.right.toFloat().coerceIn(left, width.toFloat())
        val top = plot.top.toFloat().coerceIn(0f, height.toFloat())
        val bottom = plot.bottom.toFloat().coerceIn(top, height.toFloat())
        if (right <= left || bottom <= top) return

        val save = canvas.save()
        canvas.clipRect(left, top, right, bottom)

        fun y(price: Double): Float? =
            scale.yAtPrice(price)?.takeIf { it.isFinite() }?.toFloat()

        fun drawZone(
            lower: Double?,
            upper: Double?,
            center: Double?,
            support: Boolean,
            touches: Int,
            strength: Int
        ) {
            if (lower == null || upper == null || center == null ||
                !lower.isFinite() || !upper.isFinite() || !center.isFinite() || lower > upper
            ) return
            val firstY = y(upper) ?: return
            val secondY = y(lower) ?: return
            val rawTop = minOf(firstY, secondY)
            val rawBottom = maxOf(firstY, secondY)
            val zoneTop = rawTop.coerceAtLeast(top)
            val zoneBottom = rawBottom.coerceAtMost(bottom)
            if (zoneBottom <= zoneTop) return

            val color = if (support) SUPPORT_COLOR else RESISTANCE_COLOR
            fillPaint.color = (color and 0x00FFFFFF) or 0x26000000
            canvas.drawRect(left, zoneTop, right, zoneBottom, fillPaint)

            val centerY = y(center)
            if (centerY != null && centerY >= top && centerY <= bottom) {
                linePaint.color = color
                canvas.drawLine(left, centerY, right, centerY, linePaint)
                val label = (if (support) "S" else "R") + "  " + touches + "T  " + strength
                textPaint.color = color
                val labelY = (centerY - 8f).coerceIn(top + 26f, bottom - 8f)
                canvas.drawText(label, left + 10f, labelY, textPaint)
            }
        }

        drawZone(snapshot.supportLower, snapshot.supportUpper, snapshot.supportPrice,
            true, snapshot.supportTouches, snapshot.supportStrength)
        drawZone(snapshot.resistanceLower, snapshot.resistanceUpper, snapshot.resistancePrice,
            false, snapshot.resistanceTouches, snapshot.resistanceStrength)
        canvas.restoreToCount(save)
    }

    companion object {
        private const val SUPPORT_COLOR = 0xFF35D6B0.toInt()
        private const val RESISTANCE_COLOR = 0xFFFF6B55.toInt()
    }
}
