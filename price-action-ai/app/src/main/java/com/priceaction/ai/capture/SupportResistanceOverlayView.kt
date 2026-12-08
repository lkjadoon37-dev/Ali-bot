package com.priceaction.ai.capture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.PriceScaleCalibration
import com.priceaction.ai.analysis.SwingStructureSnapshot
import com.priceaction.ai.analysis.SwingMark
import com.priceaction.ai.analysis.SmartMoneyZone

/** Transparent chart overlay. All prices share the candle/OCR calibration mapping. */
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
    private var candleCentersX: List<Float> = emptyList()
    private var smartMoneyZones: List<SmartMoneyZone> = emptyList()

    fun update(
        levels: PriceLevelSnapshot,
        scale: PriceScaleCalibration?,
        plot: ScreenPlotBounds?,
        swings: SwingStructureSnapshot? = null,
        candleCount: Int = 0,
        smcZones: List<SmartMoneyZone> = emptyList(),
        candleCenters: List<Float> = emptyList()
    ) {
        snapshot = levels
        calibration = scale
        bounds = plot
        swingSnapshot = swings
        swingCandleCount = candleCount
        candleCentersX = candleCenters
        smartMoneyZones = smcZones
        invalidate()
    }

    fun clear() {
        snapshot = PriceLevelSnapshot()
        calibration = null
        bounds = null
        swingSnapshot = null
        swingCandleCount = 0
        candleCentersX = emptyList()
        smartMoneyZones = emptyList()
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
        fun y(price: Double): Float? = scale.yAtPrice(price)?.takeIf { it.isFinite() }?.toFloat()

        fun drawZone(lower: Double?, upper: Double?, center: Double?, support: Boolean,
                     touches: Int, strength: Int, levelLabel: String) {
            if (lower == null || upper == null || center == null ||
                !lower.isFinite() || !upper.isFinite() || !center.isFinite() || lower > upper) return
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
            val centerY = y(center)?.coerceIn(top, bottom) ?: when {
                rawBottom < top -> top
                rawTop > bottom -> bottom
                else -> return
            }
            linePaint.color = color
            linePaint.strokeWidth = 2.2f
            canvas.drawLine(left, centerY, right, centerY, linePaint)
            textPaint.color = color
            textPaint.textSize = 23f
            canvas.drawText("$levelLabel  ${touches}T  $strength", left + 10f,
                (centerY - 8f).coerceIn(top + 26f, bottom - 8f), textPaint)
        }

        if (snapshot.supportZones.isNotEmpty()) snapshot.supportZones.forEachIndexed { index, zone ->
            drawZone(zone.bottomPrice, zone.topPrice, zone.centerPrice, true,
                zone.touchCount, zone.strengthScore, "S${index + 1}")
        } else drawZone(snapshot.supportLower, snapshot.supportUpper, snapshot.supportPrice,
            true, snapshot.supportTouches, snapshot.supportStrength, "S1")
        if (snapshot.resistanceZones.isNotEmpty()) snapshot.resistanceZones.forEachIndexed { index, zone ->
            drawZone(zone.bottomPrice, zone.topPrice, zone.centerPrice, false,
                zone.touchCount, zone.strengthScore, "R${index + 1}")
        } else drawZone(snapshot.resistanceLower, snapshot.resistanceUpper, snapshot.resistancePrice,
            false, snapshot.resistanceTouches, snapshot.resistanceStrength, "R1")

        // Anchor each smart-money zone to its source candle, not a free-floating
        // chart coordinate. FVG spans its three source candles; an OB marks only
        // the opposing source candle. Both zone boundaries extend horizontally.
        if (swingCandleCount > 0 && candleCentersX.size == swingCandleCount) {
            val sortedSpacings = candleCentersX.zipWithNext { a, b -> b - a }.filter { it > 0f }.sorted()
            val candleWidth = sortedSpacings.getOrNull(sortedSpacings.size / 2) ?: (right - left) / swingCandleCount.toFloat()
            smartMoneyZones.filter { it.status != "FILLED" && it.status != "INVALID" }.forEach { zone ->
                if (zone.startIndex !in candleCentersX.indices) return@forEach
                val yTop = y(zone.topPrice) ?: return@forEach
                val yBottom = y(zone.bottomPrice) ?: return@forEach
                val zoneTop = minOf(yTop, yBottom)
                val zoneBottom = maxOf(yTop, yBottom)
                val sourceCenter = candleCentersX[zone.startIndex].coerceIn(left, right)
                val sourceEndIndex = if (zone.kind == "FVG") {
                    (zone.startIndex + 2).coerceAtMost(candleCentersX.lastIndex)
                } else zone.startIndex
                val sourceEndCenter = candleCentersX[sourceEndIndex].coerceIn(sourceCenter, right)
                val sourceLeft = (sourceCenter - candleWidth / 2f).coerceAtLeast(left)
                val sourceRight = (sourceEndCenter + candleWidth / 2f).coerceAtMost(right)
                val color = when {
                    zone.kind == "FVG" && zone.direction == "BULLISH" -> FVG_BULL_COLOR
                    zone.kind == "FVG" -> FVG_BEAR_COLOR
                    zone.direction == "BULLISH" -> OB_BULL_COLOR
                    else -> OB_BEAR_COLOR
                }
                fillPaint.color = (color and 0x00FFFFFF) or 0x38000000
                val clippedTop = zoneTop.coerceAtLeast(top)
                val clippedBottom = zoneBottom.coerceAtMost(bottom)
                if (clippedBottom > clippedTop && sourceRight > sourceLeft) {
                    canvas.drawRect(sourceLeft, clippedTop, sourceRight, clippedBottom, fillPaint)
                    linePaint.color = color
                    linePaint.strokeWidth = if (zone.kind == "OB") 2.5f else 1.8f
                    canvas.drawRect(sourceLeft, clippedTop, sourceRight, clippedBottom, linePaint)
                    // Keep both exact zone prices visible from the source candle onward.
                    canvas.drawLine(sourceCenter, clippedTop, right, clippedTop, linePaint)
                    canvas.drawLine(sourceCenter, clippedBottom, right, clippedBottom, linePaint)
                    textPaint.color = color
                    textPaint.textSize = 18f
                    val label = "${zone.direction} ${zone.kind} ${zone.status}"
                    val labelX = (sourceLeft + 3f).coerceAtMost((right - textPaint.measureText(label)).coerceAtLeast(left))
                    val labelY = (clippedTop + 18f).coerceIn(top + 18f, bottom - 4f)
                    canvas.drawText(label, labelX, labelY, textPaint)
                    // Show the qualification reason beside the zone, not just its colour.
                    val reason = zone.validationReason.take(72)
                    textPaint.textSize = 14f
                    canvas.drawText(reason, labelX,
                        (labelY + 16f).coerceAtMost(bottom - 3f), textPaint)
                    textPaint.textSize = 18f
                }
            }
        }

        fun drawSwing(mark: SwingMark) {
            if (mark.candleIndex !in candleCentersX.indices) return
            val markerY = y(mark.price)?.coerceIn(top, bottom) ?: return
            val markerX = candleCentersX[mark.candleIndex].coerceIn(left + 2f, right - 2f)
            val isHigh = mark.kind == "SH" || mark.kind == "ESH"
            val color = when (mark.kind) {
                "ESH" -> EXTREME_HIGH_COLOR
                "ESL" -> EXTREME_LOW_COLOR
                "SH" -> SWING_HIGH_COLOR
                else -> SWING_LOW_COLOR
            }
            // A swing is a horizontal price level starting at its exact pivot candle.
            linePaint.color = color
            linePaint.strokeWidth = if (mark.isExtreme) 2.8f else 1.8f
            canvas.drawLine(markerX, markerY, right, markerY, linePaint)
            canvas.drawCircle(markerX, markerY, if (mark.isExtreme) 5.5f else 3.5f, linePaint)
            textPaint.color = color
            textPaint.textSize = if (mark.isExtreme) 20f else 18f
            val label = mark.kind + " " + mark.structure
            val labelY = (if (isHigh) markerY - 10f else markerY + 24f)
                .coerceIn(top + 22f, bottom - 6f)
            val labelX = (markerX - textPaint.measureText(label) / 2f)
                .coerceIn(left + 2f, (right - textPaint.measureText(label) - 2f).coerceAtLeast(left + 2f))
            canvas.drawText(label, labelX, labelY, textPaint)
        }

        swingSnapshot?.let { swings ->
            val marks = (swings.regularSwingHighs + swings.regularSwingLows +
                listOfNotNull(swings.extremeSwingHigh, swings.extremeSwingLow))
                .sortedBy { it.candleIndex }
            // Do not join alternating pivots with a zigzag. Each pivot draws
            // its own horizontal price line from the originating candle.
            marks.forEach(::drawSwing)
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
        private const val FVG_BULL_COLOR = 0xFF26A69A.toInt()
        private const val FVG_BEAR_COLOR = 0xFFEF5350.toInt()
        private const val OB_BULL_COLOR = 0xFF42A5F5.toInt()
        private const val OB_BEAR_COLOR = 0xFFFFA726.toInt()
    }
}
