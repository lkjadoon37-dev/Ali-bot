
package com.example.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.example.model.Candle
import com.example.model.SampleScenarioType

data class SampleChartPackage(
    val scenario: SampleScenarioType,
    val bitmap: Bitmap,
    val expectedCandles: List<Candle>,
    val pairLabel: String,
    val timeframe: String,
    val countdown: String,
)

object SampleChartGenerator {

    fun generateScenario(type: SampleScenarioType): SampleChartPackage {
        val candles = buildCandlesForScenario(type)

        val (pair, timeframe, countdown, hideLabels) =
            when (type) {
                SampleScenarioType.BULLISH_SUPPORT_BOUNCE ->
                    Quadruple("EUR/USD (OTC)", "M1", "00:41", false)

                SampleScenarioType.BEARISH_RESISTANCE_REJECT ->
                    Quadruple("GBP/JPY (OTC)", "M1", "00:36", false)

                SampleScenarioType.CHOPPY_SIDEWAYS_WAIT ->
                    Quadruple("USD/BRL (OTC)", "M1", "00:29", false)

                SampleScenarioType.OCR_MISSING_LABELS_FALLBACK ->
                    Quadruple("EUR/USD (OTC)", "M1", "00:18", true)
            }

        val bitmap = renderQuotexStyleChartBitmap(
            candles = candles,
            pairLabel = pair,
            timeframe = timeframe,
            countdown = countdown,
            hideOcrLabels = hideLabels,
        )

        return SampleChartPackage(
            scenario = type,
            bitmap = bitmap,
            expectedCandles = candles,
            pairLabel = if (hideLabels) "OBSCURED" else pair,
            timeframe = timeframe,
            countdown = countdown,
        )
    }

    private data class Quadruple(
        val pair: String,
        val timeframe: String,
        val countdown: String,
        val hideLabels: Boolean,
    )

    fun buildCandlesForScenario(type: SampleScenarioType): List<Candle> {
        return when (type) {
            SampleScenarioType.BULLISH_SUPPORT_BOUNCE -> {
                listOf(
                    Candle(0, 1.0846, 1.0849, 1.0842, 1.0848),
                    Candle(1, 1.0848, 1.0853, 1.0847, 1.0852),
                    Candle(2, 1.0852, 1.0854, 1.0845, 1.0846),
                    Candle(3, 1.0846, 1.0848, 1.0842, 1.0845),
                    Candle(4, 1.0845, 1.0851, 1.0844, 1.0850),
                    Candle(5, 1.0850, 1.0855, 1.0849, 1.0854),
                    Candle(6, 1.0854, 1.0856, 1.0848, 1.0849),
                    Candle(7, 1.0849, 1.0850, 1.0842, 1.0844),
                    Candle(8, 1.0844, 1.0849, 1.0843, 1.0848),
                    Candle(9, 1.0848, 1.0852, 1.0847, 1.0851),
                    Candle(10, 1.0851, 1.0853, 1.0846, 1.0847),
                    Candle(11, 1.0847, 1.0848, 1.0842, 1.0843),
                    Candle(12, 1.0843, 1.0847, 1.0842, 1.0846),
                    Candle(13, 1.0846, 1.0850, 1.0845, 1.0849),
                    Candle(14, 1.0849, 1.0851, 1.0846, 1.0847),
                    Candle(15, 1.0847, 1.0849, 1.0843, 1.0844),
                    Candle(16, 1.0844, 1.0846, 1.0841, 1.0843),
                    Candle(17, 1.0843, 1.0845, 1.0841, 1.0842),
                    Candle(18, 1.0842, 1.0845, 1.0841, 1.0844),
                    Candle(19, 1.0844, 1.0848, 1.0842, 1.0847),
                    Candle(20, 1.0847, 1.0850, 1.08418, 1.0849),
                    Candle(21, 1.0849, 1.08565, 1.08420, 1.08555),
                )
            }

            SampleScenarioType.BEARISH_RESISTANCE_REJECT -> {
                listOf(
                    Candle(0, 192.41, 192.48, 192.39, 192.42),
                    Candle(1, 192.42, 192.43, 192.35, 192.36),
                    Candle(2, 192.36, 192.41, 192.34, 192.40),
                    Candle(3, 192.40, 192.48, 192.39, 192.44),
                    Candle(4, 192.44, 192.45, 192.37, 192.38),
                    Candle(5, 192.38, 192.40, 192.32, 192.33),
                    Candle(6, 192.33, 192.38, 192.31, 192.37),
                    Candle(7, 192.37, 192.44, 192.36, 192.43),
                    Candle(8, 192.43, 192.48, 192.40, 192.41),
                    Candle(9, 192.41, 192.42, 192.34, 192.35),
                    Candle(10, 192.35, 192.39, 192.33, 192.38),
                    Candle(11, 192.38, 192.43, 192.37, 192.41),
                    Candle(12, 192.41, 192.45, 192.38, 192.39),
                    Candle(13, 192.39, 192.42, 192.36, 192.37),
                    Candle(14, 192.37, 192.41, 192.35, 192.40),
                    Candle(15, 192.40, 192.44, 192.39, 192.43),
                    Candle(16, 192.43, 192.47, 192.41, 192.45),
                    Candle(17, 192.45, 192.48, 192.42, 192.44),
                    Candle(18, 192.44, 192.47, 192.40, 192.41),
                    Candle(19, 192.41, 192.482, 192.38, 192.39),
                    Candle(20, 192.39, 192.485, 192.36, 192.37),
                    Candle(21, 192.37, 192.478, 192.29, 192.30),
                )
            }

            SampleScenarioType.CHOPPY_SIDEWAYS_WAIT -> {
                listOf(
                    Candle(0, 5.4120, 5.4125, 5.4116, 5.4122),
                    Candle(1, 5.4122, 5.4126, 5.4117, 5.4119),
                    Candle(2, 5.4119, 5.4124, 5.4116, 5.4121),
                    Candle(3, 5.4121, 5.4125, 5.4117, 5.4118),
                    Candle(4, 5.4118, 5.4124, 5.4116, 5.4122),
                    Candle(5, 5.4122, 5.4125, 5.4118, 5.4120),
                    Candle(6, 5.4120, 5.4124, 5.4117, 5.4121),
                    Candle(7, 5.4121, 5.4124, 5.4117, 5.4119),
                    Candle(8, 5.4119, 5.4123, 5.4116, 5.4121),
                    Candle(9, 5.4121, 5.4124, 5.4118, 5.4120),
                    Candle(10, 5.4120, 5.4123, 5.4117, 5.4121),
                    Candle(11, 5.4121, 5.4124, 5.4117, 5.4119),
                    Candle(12, 5.4119, 5.4123, 5.4116, 5.4120),
                    Candle(13, 5.4120, 5.4124, 5.4117, 5.4118),
                    Candle(14, 5.4118, 5.4123, 5.4117, 5.4121),
                    Candle(15, 5.4121, 5.4124, 5.4118, 5.4120),
                    Candle(16, 5.4120, 5.4123, 5.4117, 5.4119),
                    Candle(17, 5.4119, 5.4123, 5.4117, 5.4121),
                    Candle(18, 5.4121, 5.4124, 5.4118, 5.4120),
                    Candle(19, 5.4120, 5.4123, 5.4117, 5.4121),
                    Candle(20, 5.4121, 5.4124, 5.4118, 5.4120),
                    Candle(21, 5.4120, 5.41235, 5.41175, 5.41202),
                )
            }

            SampleScenarioType.OCR_MISSING_LABELS_FALLBACK -> {
                buildCandlesForScenario(
                    SampleScenarioType.BULLISH_SUPPORT_BOUNCE
                )
            }
        }
    }

    private fun renderQuotexStyleChartBitmap(
        candles: List<Candle>,
        pairLabel: String,
        timeframe: String,
        countdown: String,
        hideOcrLabels: Boolean,
    ): Bitmap {
        val w = 1080
        val h = 720
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.rgb(19, 25, 38))

        val gridPaint = Paint().apply {
            color = Color.rgb(34, 44, 64)
            strokeWidth = 1.5f
        }

        for (i in 1..6) {
            val gy = h * 0.14f + (h * 0.64f) * (i / 7f)
            canvas.drawLine(30f, gy, w * 0.82f, gy, gridPaint)
        }

        for (i in 1..6) {
            val gx = w * 0.06f + (w * 0.74f) * (i / 7f)
            canvas.drawLine(gx, h * 0.14f, gx, h * 0.78f, gridPaint)
        }

        val minPrice = candles.minOf { it.low }
        val maxPrice = candles.maxOf { it.high }
        val span = (maxPrice - minPrice).coerceAtLeast(1e-6)
        val paddedMin = minPrice - span * 0.12
        val paddedMax = maxPrice + span * 0.12
        val paddedSpan = paddedMax - paddedMin

        val chartTop = h * 0.16f
        val chartBottom = h * 0.76f
        val chartHeight = chartBottom - chartTop

        fun priceToY(price: Double): Float {
            val norm = ((price - paddedMin) / paddedSpan).toFloat()
            return chartBottom - norm * chartHeight
        }

        val chartLeft = w * 0.06f
        val chartRight = w * 0.78f
        val slotWidth = (chartRight - chartLeft) / candles.size.coerceAtLeast(1)
        val bodyWidth = (slotWidth * 0.62f).coerceIn(10f, 28f)

        val bullPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0, 210, 118)
        }

        val bearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(245, 58, 86)
        }

        val wickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 3f
        }

        candles.forEachIndexed { index, candle ->
            val cx = chartLeft + slotWidth * index + slotWidth * 0.5f
            val paint = if (candle.isBullish) bullPaint else bearPaint
            wickPaint.color = paint.color

            val yHigh = priceToY(candle.high)
            val yLow = priceToY(candle.low)
            val yOpen = priceToY(candle.open)
            val yClose = priceToY(candle.close)

            canvas.drawLine(cx, yHigh, cx, yLow, wickPaint)

            val top = minOf(yOpen, yClose)
            val bottom = maxOf(yOpen, yClose).coerceAtLeast(top + 4f)

            canvas.drawRect(
                RectF(
                    cx - bodyWidth / 2f,
                    top,
                    cx + bodyWidth / 2f,
                    bottom,
                ),
                paint,
            )
        }

        if (!hideOcrLabels) {
            val headerBg = Paint().apply {
                color = Color.rgb(28, 36, 54)
            }

            canvas.drawRoundRect(
                RectF(28f, 20f, 430f, 82f),
                14f,
                14f,
                headerBg,
            )

            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 30f
                isFakeBoldText = true
            }

            canvas.drawText(pairLabel, 48f, 60f, textPaint)

            val tfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(56, 189, 248)
                textSize = 26f
                isFakeBoldText = true
            }

            canvas.drawText(
                "$timeframe  $countdown",
                460f,
                58f,
                tfPaint,
            )

            val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(185, 198, 218)
                textSize = 24f
            }

            val decimals = if (maxPrice > 50.0) 3 else 5
            val ticks = 5

            for (i in 0 until ticks) {
                val fraction = i / (ticks - 1f)
                val price = paddedMax - fraction * paddedSpan
                val y = chartTop + fraction * chartHeight
                val formatted = String.format(
                    "%.${decimals}f",
                    price,
                )

                canvas.drawText(
                    formatted,
                    w * 0.84f,
                    y + 8f,
                    scalePaint,
                )
            }

            val currentPrice = candles.last().close
            val currentY = priceToY(currentPrice)

            val badgePaint = Paint().apply {
                color = Color.rgb(0, 175, 100)
            }

            canvas.drawRoundRect(
                RectF(
                    w * 0.825f,
                    currentY - 18f,
                    w - 16f,
                    currentY + 18f,
                ),
                8f,
                8f,
                badgePaint,
            )

            val currentTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 23f
                isFakeBoldText = true
            }

            canvas.drawText(
                String.format(
                    "%.${decimals}f",
                    currentPrice,
                ),
                w * 0.838f,
                currentY + 8f,
                currentTextPaint,
            )
        }

        return bitmap
    }
}
