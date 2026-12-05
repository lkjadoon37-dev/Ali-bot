package com.priceaction.ai.capture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.PriceScaleCalibration
import com.priceaction.ai.analysis.SwingStructureSnapshot
import com.priceaction.ai.analysis.SwingMark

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
    private var swingSnapshot: SwingStructureSnapshot? = null
    private var swingCandleCount: Int = 0

    fun update(
        levels: PriceLevelSnapshot,
        scale: PriceScaleCalibration?,
        plot: ScreenPlotBounds?,
        swings: SwingStructureSnapshot? = null,
        candleCount: Int = 0
    ) {
        snapshot = levels
        calibration = scale
        bounds = plot
        swingSnapshot = swings
        swingCandleCount = candleCount
        invalidate()
    }

    fun clear() {
        snapshot = PriceLevelSnapshot()
        calibration = null
        bounds = null
        swingSnapshot = null
        swingCandleCount = 0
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
            strength: Int,
            levelLabel: String
        ) {
            if (lower == null || upper == null || center == null ||
                !lower.isFinite() || !upper.isFinite() || !center.isFinite() || lower > upper
            ) return
            val firstY = y(upper) ?: return
            val secondY = y(lower) ?: return
            val rawTop = minOf(firstY, secondY)
            val rawBottom = maxOf(firstY, secondY)
            val clipped = clampOverlayZone(firstY, secondY, top, bottom)

            val color = if (support) SUPPORT_COLOR else RESISTANCE_COLOR
            if (clipped != null) {
                fillPaint.color = (color and 0x00FFFFFF) or 0x26000000
                canvas.drawRect(left, clipped.top, right, clipped.bottom, fillPaint)
            }

            // Keep extreme wick levels visible when their mapped Y falls just
            // outside the plot: pin the marking to the nearest chart boundary.
            val centerY = y(center)?.coerceIn(top, bottom) ?: when {
                rawBottom < top -> top
                rawTop > bottom -> bottom
                else -> return
            }
            linePaint.color = color
            canvas.drawLine(left, centerY, right, centerY, linePaint)
            val label = levelLabel + "  " + touches + "T  " + strength
            textPaint.color = color
            val labelY = (centerY - 8f).coerceIn(top + 26f, bottom - 8f)
            canvas.drawText(label, left + 10f, labelY, textPaint)
        }

        if (snapshot.supportZones.isNotEmpty()) {
            snapshot.supportZones.forEachIndexed { index, zone ->
                drawZone(zone.bottomPrice, zone.topPrice, zone.centerPrice,
                    true, zone.touchCount, zone.strengthScore, "S${index + 1}")
            }
        } else {
            drawZone(snapshot.supportLower, snapshot.supportUpper, snapshot.supportPrice,
                true, snapshot.supportTouches, snapshot.supportStrength, "S1")
        }
        if (snapshot.resistanceZones.isNotEmpty()) {
            snapshot.resistanceZones.forEachIndexed { index, zone ->
                drawZone(zone.bottomPrice, zone.topPrice, zone.centerPrice,
                    false, zone.touchCount, zone.strengthScore, "R${index + 1}")
            }
        } else {
            drawZone(snapshot.resistanceLower, snapshot.resistanceUpper, snapshot.resistancePrice,
                false, snapshot.resistanceTouches, snapshot.resistanceStrength, "R1")
        }
        fun drawSwing(mark: SwingMark) {
            if (swingCandleCount <= 0) return
            val markerY = y(mark.price)?.coerceIn(top, bottom) ?: return
            val markerX = (left + ((mark.candleIndex + 0.5f) / swingCandleCount) *
                (right - left)).coerceIn(left + 12f, right - 12f)
            val isHigh = mark.kind == "SH" || mark.kind == "ESH"
            val color = when (mark.kind) {
                "ESH" -> EXTREME_HIGH_COLOR
                "ESL" -> EXTREME_LOW_COLOR
                "SH" -> SWING_HIGH_COLOR
                else -> SWING_LOW_COLOR
            }
            linePaint.color = color
            linePaint.strokeWidth = if (mark.isExtreme) 2.8f else 1.8f
            canvas.drawCircle(markerX, markerY, if (mark.isExtreme) 5.5f else 3.5f, linePaint)
            textPaint.color = color
            textPaint.textSize = if (mark.isExtreme) 23f else 20f
            val label = mark.kind + " " + mark.structure
            val rawLabelY = if (isHigh) markerY - 10f else markerY + 24f
            val labelY = rawLabelY.coerceIn(top + 22f, bottom - 6f)
            val labelX = (markerX + 7f).coerceIn(left + 4f, right - 100f)
            canvas.drawText(label, labelX, labelY, textPaint)
        }

        swingSnapshot?.let { swings ->
            swings.regularSwingHighs.forEach(::drawSwing)
            swings.regularSwingLows.forEach(::drawSwing)
            swings.extremeSwingHigh?.let(::drawSwing)
            swings.extremeSwingLow?.let(::drawSwing)
        }

        textPaint.textSize = 25f
        linePaint.strokeWidth = 2.2f

        canvas.restoreToCount(save)
    }

    companion object {
        private const val SUPPORT_COLOR = 0xFF35D6B0.toInt()
        private const val RESISTANCE_COLOR = 0xFFFF6B55.toInt()
        private const val SWING_HIGH_COLOR = 0xFFFFB74D.toInt()
        private const val SWING_LOW_COLOR = 0xFF64B5F6.toInt()
        private const val EXTREME_HIGH_COLOR = 0xFFFF5252.toInt()
        private const val EXTREME_LOW_COLOR = 0xFF00E676.toInt()
    }
}
