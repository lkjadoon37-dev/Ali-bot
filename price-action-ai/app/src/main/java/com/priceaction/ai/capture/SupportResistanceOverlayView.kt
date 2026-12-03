package com.priceaction.ai.capture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.priceaction.ai.analysis.PriceLevelSnapshot
import java.util.Locale

/**
 * Transparent, non-touchable chart overlay. Values are refreshed only after a closed candle.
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
    private var topPrice: Double? = null
    private var bottomPrice: Double? = null

    fun update(levels: PriceLevelSnapshot, chartTop: Double?, chartBottom: Double?) {
        snapshot = levels
        topPrice = chartTop
        bottomPrice = chartBottom
        invalidate()
    }

    fun clear() {
        snapshot = PriceLevelSnapshot()
        topPrice = null
        bottomPrice = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = topPrice ?: return
        val bottom = bottomPrice ?: return
        if (!top.isFinite() || !bottom.isFinite() || top <= bottom) return

        val plotTop = height * CHART_TOP_FRACTION
        val plotBottom = height * CHART_BOTTOM_FRACTION
        val plotHeight = plotBottom - plotTop
        if (plotHeight <= 0f) return
        val left = width * PLOT_LEFT_FRACTION
        val right = width * PLOT_RIGHT_FRACTION
        val save = canvas.save()
        canvas.clipRect(left, plotTop, right, plotBottom)

        fun y(price: Double): Float =
            (plotTop + ((top - price) / (top - bottom) * plotHeight)).toFloat()

        fun drawZone(lower: Double?, upper: Double?, price: Double?, support: Boolean, touches: Int, strength: Int) {
            if (lower == null || upper == null || price == null) return
            if (!lower.isFinite() || !upper.isFinite() || lower <= bottom || upper >= top) return
            val color = if (support) SUPPORT_COLOR else RESISTANCE_COLOR
            val y1 = y(upper)
            val y2 = y(lower)
            if (y1 < plotTop - 2f || y2 > plotBottom + 2f) return
            fillPaint.color = (color and 0x00FFFFFF) or 0x26000000
            canvas.drawRect(left, y1, right, y2, fillPaint)
            linePaint.color = color
            canvas.drawLine(left, y(price), right, y(price), linePaint)
            val label = (if (support) "S" else "R") + "  " + touches + "T  " + strength
            textPaint.color = color
            canvas.drawText(label, left + 10f, (y(price) - 8f).coerceIn(plotTop + 26f, plotBottom - 8f), textPaint)
        }

        drawZone(snapshot.supportLower, snapshot.supportUpper, snapshot.supportPrice,
            true, snapshot.supportTouches, snapshot.supportStrength)
        drawZone(snapshot.resistanceLower, snapshot.resistanceUpper, snapshot.resistancePrice,
            false, snapshot.resistanceTouches, snapshot.resistanceStrength)
        canvas.restoreToCount(save)
    }

    companion object {
        private const val CHART_TOP_FRACTION = 0.14f
        private const val CHART_BOTTOM_FRACTION = 0.78f
        private const val PLOT_LEFT_FRACTION = 0.04f
        private const val PLOT_RIGHT_FRACTION = 0.82f
        private const val SUPPORT_COLOR = 0xFF35D6B0.toInt()
        private const val RESISTANCE_COLOR = 0xFFFF6B55.toInt()
    }
}
