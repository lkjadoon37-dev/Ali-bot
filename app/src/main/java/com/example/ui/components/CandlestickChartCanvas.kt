
package com.example.ui.components

import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SignalAnalysisResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CandlestickChartCard(
    result: SignalAnalysisResult,
    modifier: Modifier = Modifier,
) {
    val trading = LocalTradingColors.current

    var showEma by remember { mutableStateOf(true) }
    var showSrLevels by remember { mutableStateOf(true) }
    var showSmc by remember { mutableStateOf(true) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            trading.cardBorder
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "M1 Structure & Indicator Overlay",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Text(
                    text = "${result.candles.size} candles",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OverlayToggleChip(
                    label = "EMA 9 / 21",
                    dotColor = trading.cyanAccent,
                    active = showEma,
                    testTag = "toggle_ema_chip",
                    onClick = { showEma = !showEma },
                )

                OverlayToggleChip(
                    label = "S/R Zones",
                    dotColor = trading.callColor,
                    active = showSrLevels,
                    testTag = "toggle_sr_chip",
                    onClick = { showSrLevels = !showSrLevels },
                )

                OverlayToggleChip(
                    label = "SMC / BOS / OB / FVG",
                    dotColor = Color(0xFFB388FF),
                    active = showSmc,
                    testTag = "toggle_smc_chip",
                    onClick = { showSmc = !showSmc },
                )
            }

            Spacer(Modifier.height(12.dp))

            // Keep the current market price visible above the chart instead of
            // relying only on small labels drawn at the chart's right edge.
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = trading.chartBackground,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    trading.cardBorder
                ),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "CURRENT PRICE",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (result.currentPrice.isFinite() && result.currentPrice > 0.0) {
                            "%.5f".format(result.currentPrice)
                        } else {
                            "PRICE UNAVAILABLE"
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (result.priceIsNormalizedFallback) {
                            "WARNING: NORMALIZED / FALLBACK PRICE"
                        } else {
                            "LIVE SCREEN PRICE • ${result.timeframeLabel}"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (result.priceIsNormalizedFallback) {
                            trading.putColor
                        } else {
                            trading.callColor
                        },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = trading.chartBackground,
                shape = RoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    trading.cardBorder
                ),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = "SMART MONEY CONCEPTS (SMC)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Structure: ${result.smcStructure}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF40C4FF),
                    )
                    Text(
                        text = "Liquidity sweep: ${result.smcLiquiditySweep}",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Fair Value Gap: ${result.smcFvgStatus} (${result.smcFvgDirection})",
                        fontSize = 13.sp,
                        color = Color(0xFFB388FF),
                    )
                    Text(
                        text = "Order Block: ${result.smcOrderBlockStatus} (${result.smcOrderBlockDirection})",
                        fontSize = 13.sp,
                        color = Color(0xFFFFD740),
                    )
                    Text(
                        text = "SMC Signal: ${result.smcSignal.label} • ${result.smcConfidencePercent}%",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = when (result.smcSignal) {
                            com.example.model.SignalAction.CALL -> trading.callColor
                            com.example.model.SignalAction.PUT -> trading.putColor
                            com.example.model.SignalAction.WAIT -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        text = result.smcSummary,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(trading.chartBackground)
                    .border(
                        1.dp,
                        trading.cardBorder,
                        RoundedCornerShape(14.dp)
                    )
                    .padding(
                        horizontal = 8.dp,
                        vertical = 10.dp
                    )
            ) {
                CandlestickChartCanvas(
                    result = result,
                    showEma = showEma,
                    showSrLevels = showSrLevels,
                    showSmc = showSmc,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("candlestick_chart_canvas"),
                )
            }
        }
    }
}

@Composable
private fun OverlayToggleChip(
    label: String,
    dotColor: Color,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val bg = if (active) {
        dotColor.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    }

    val borderColor = if (active) {
        dotColor.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    }

    Row(
        modifier = Modifier
            .testTag(testTag)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .border(
                1.dp,
                borderColor,
                RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(
                horizontal = 10.dp,
                vertical = 6.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(
                    if (active) {
                        dotColor
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
        )

        Spacer(Modifier.width(6.dp))

        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
fun CandlestickChartCanvas(
    result: SignalAnalysisResult,
    showEma: Boolean,
    showSrLevels: Boolean,
    showSmc: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val candles = result.candles
    if (candles.isEmpty()) return

    val indicators = result.indicators
    val sr = result.srSummary

    val callColor = Color(0xFF00E676)
    val putColor = Color(0xFFFF3D57)
    val ema9Color = Color(0xFF38BDF8)
    val ema21Color = Color(0xFFFFB300)

    val bosColor = Color(0xFF40C4FF)
    val chochColor = Color(0xFFFFD740)
    val fvgColor = Color(0xFF7C4DFF)
    val bullishObColor = Color(0xFF00C853)
    val bearishObColor = Color(0xFFFF5252)
    val swingColor = Color(0xFFB0BEC5)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Right-side space is reserved for exact price labels.
        val labelWidth = 76f
        val chartRight = (w - labelWidth).coerceAtLeast(20f)
        val priceAreaBottom = h - 8f

        val allPrices = buildList {
            candles.forEach {
                add(it.high)
                add(it.low)
            }

            if (showEma) {
                addAll(indicators.ema9Series)
                addAll(indicators.ema21Series)
            }

            if (showSrLevels) {
                sr.immediateSupport?.let { add(it.price) }
                sr.strongSupport?.let { add(it.price) }
                sr.immediateResistance?.let { add(it.price) }
                sr.strongResistance?.let { add(it.price) }
            }

            if (showSmc) {
                result.smcStructureBreakPrice?.let { add(it) }
                result.smcSwingHighPrice?.let { add(it) }
                result.smcSwingLowPrice?.let { add(it) }

                result.smcFvgLowerPrice?.let { add(it) }
                result.smcFvgUpperPrice?.let { add(it) }

                result.smcOrderBlockLowerPrice?.let { add(it) }
                result.smcOrderBlockUpperPrice?.let { add(it) }
            }
        }.filter { it.isFinite() }

        val rawMin = allPrices.minOrNull() ?: 0.0
        val rawMax = allPrices.maxOrNull() ?: 1.0
        val span = (rawMax - rawMin).coerceAtLeast(1e-6)

        val minP = rawMin - span * 0.08
        val maxP = rawMax + span * 0.08
        val totalSpan = (maxP - minP).coerceAtLeast(1e-6)

        fun priceToY(price: Double): Float {
            val normalized = ((price - minP) / totalSpan).toFloat()
            return priceAreaBottom -
                normalized * (priceAreaBottom - 8f)
        }

        val gridColor = Color(0xFF1E293B)

        for (i in 0..4) {
            val gy = 8f +
                (priceAreaBottom - 8f) * (i / 4f)

            drawLine(
                color = gridColor,
                start = Offset(0f, gy),
                end = Offset(chartRight, gy),
                strokeWidth = 1f,
            )
        }

        val count = candles.size
        val slotW = chartRight / count.coerceAtLeast(1)
        val bodyW = (slotW * 0.56f).coerceIn(2f, 18f)

        val nativeCanvas = drawContext.canvas.nativeCanvas

        val textPaint = AndroidPaint().apply {
            isAntiAlias = true
            textSize = 10f
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.MONOSPACE
        }

        val labelPaint = AndroidPaint().apply {
            isAntiAlias = true
            textSize = 10f
            color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        fun priceText(price: Double): String {
            val decimals = if (abs(price) >= 100.0) 3 else 5
            return "%.${decimals}f".format(price)
        }

        fun drawPriceLabel(
            price: Double,
            label: String,
            color: Color,
        ) {
            val y = priceToY(price)

            if (y < 7f || y > priceAreaBottom) return

            val androidColor = android.graphics.Color.rgb(
                (color.red * 255).toInt(),
                (color.green * 255).toInt(),
                (color.blue * 255).toInt()
            )

            labelPaint.color = androidColor

            val text = "$label ${priceText(price)}"

            nativeCanvas.drawText(
                text,
                chartRight + 3f,
                y + 4f,
                labelPaint
            )
        }

        fun drawLevel(
            price: Double,
            label: String,
            color: Color,
            strokeWidth: Float = 1.5f,
            dashed: Boolean = false,
        ) {
            val y = priceToY(price)

            if (y < 5f || y > priceAreaBottom) return

            val effect = if (dashed) {
                PathEffect.dashPathEffect(
                    floatArrayOf(7f, 5f),
                    0f
                )
            } else {
                null
            }

            drawLine(
                color = color,
                start = Offset(0f, y),
                end = Offset(chartRight, y),
                strokeWidth = strokeWidth,
                pathEffect = effect,
            )

            drawPriceLabel(price, label, color)
        }

        // FVG: actual three-candle gap boundaries from analyzer.
        if (
            showSmc &&
            result.smcFvgActive &&
            result.smcFvgLowerPrice != null &&
            result.smcFvgUpperPrice != null
        ) {
            val lower = result.smcFvgLowerPrice
            val upper = result.smcFvgUpperPrice

            val top = priceToY(maxOf(lower, upper))
            val bottom = priceToY(minOf(lower, upper))

            if (bottom > 0f && top < priceAreaBottom) {
                drawRect(
                    color = fvgColor.copy(alpha = 0.18f),
                    topLeft = Offset(0f, top),
                    size = Size(
                        chartRight,
                        (bottom - top).coerceAtLeast(1f)
                    ),
                )

                drawLine(
                    color = fvgColor,
                    start = Offset(0f, top),
                    end = Offset(chartRight, top),
                    strokeWidth = 1.4f,
                )

                drawLine(
                    color = fvgColor.copy(alpha = 0.8f),
                    start = Offset(0f, bottom),
                    end = Offset(chartRight, bottom),
                    strokeWidth = 1.4f,
                )

                drawPriceLabel(upper, "FVG H", fvgColor)
                drawPriceLabel(lower, "FVG L", fvgColor)
            }
        }

        // Order Block: actual detected opposite candle price range.
        if (
            showSmc &&
            result.smcOrderBlockLowerPrice != null &&
            result.smcOrderBlockUpperPrice != null
        ) {
            val lower = result.smcOrderBlockLowerPrice
            val upper = result.smcOrderBlockUpperPrice

            val zoneColor = when (
                result.smcOrderBlockDirection.uppercase()
            ) {
                "BULLISH" -> bullishObColor
                "BEARISH" -> bearishObColor
                else -> null
            }

            if (zoneColor != null && upper > lower) {
                val top = priceToY(upper)
                val bottom = priceToY(lower)

                if (bottom > 0f && top < priceAreaBottom) {
                    drawRect(
                        color = zoneColor.copy(alpha = 0.14f),
                        topLeft = Offset(0f, top),
                        size = Size(
                            chartRight,
                            (bottom - top).coerceAtLeast(1f)
                        ),
                    )

                    drawLine(
                        color = zoneColor,
                        start = Offset(0f, top),
                        end = Offset(chartRight, top),
                        strokeWidth = 1.5f,
                    )

                    drawLine(
                        color = zoneColor,
                        start = Offset(0f, bottom),
                        end = Offset(chartRight, bottom),
                        strokeWidth = 1.5f,
                    )

                    drawPriceLabel(upper, "OB H", zoneColor)
                    drawPriceLabel(lower, "OB L", zoneColor)
                }
            }
        }

        // Support and Resistance levels from detected price zones.
        if (showSrLevels) {
            sr.strongSupport?.let {
                drawLevel(
                    it.price,
                    "S",
                    callColor,
                    2f
                )
            }

            sr.immediateSupport?.let {
                drawLevel(
                    it.price,
                    "S",
                    Color(0xFF5EEAD4),
                    1.4f,
                    true
                )
            }

            sr.strongResistance?.let {
                drawLevel(
                    it.price,
                    "R",
                    putColor,
                    2f
                )
            }

            sr.immediateResistance?.let {
                drawLevel(
                    it.price,
                    "R",
                    Color(0xFFFDA4AF),
                    1.4f,
                    true
                )
            }
        }

        // Actual broken swing level for BOS / CHoCH.
        if (showSmc) {
            val structure = result.smcStructure.uppercase()
            val breakPrice = result.smcStructureBreakPrice

            if (breakPrice != null && breakPrice.isFinite()) {
                val isChoch = structure.contains("CHOCH")
                val isBos = structure.contains("BOS")

                if (isChoch || isBos) {
                    val label = if (isChoch) "CHoCH" else "BOS"
                    val color = if (isChoch) chochColor else bosColor

                    drawLevel(
                        price = breakPrice,
                        label = label,
                        color = color,
                        strokeWidth = 2.4f,
                        dashed = false
                    )
                }
            }

            // Confirmed swing reference levels.
            result.smcSwingHighPrice?.let {
                drawLevel(
                    price = it,
                    label = "Swing H",
                    color = swingColor.copy(alpha = 0.65f),
                    strokeWidth = 1f,
                    dashed = true
                )
            }

            result.smcSwingLowPrice?.let {
                drawLevel(
                    price = it,
                    label = "Swing L",
                    color = swingColor.copy(alpha = 0.65f),
                    strokeWidth = 1f,
                    dashed = true
                )
            }
        }

        // Candlesticks.
        candles.forEachIndexed { index, candle ->
            val cx = slotW * index + slotW * 0.5f
            val color = if (candle.isBullish) callColor else putColor

            val yHigh = priceToY(candle.high)
            val yLow = priceToY(candle.low)
            val yOpen = priceToY(candle.open)
            val yClose = priceToY(candle.close)

            drawLine(
                color = color,
                start = Offset(cx, yHigh),
                end = Offset(cx, yLow),
                strokeWidth = 2.2f,
                cap = StrokeCap.Round,
            )

            val top = minOf(yOpen, yClose)
            val bodyHeight = (
                maxOf(yOpen, yClose) - top
            ).coerceAtLeast(2.5f)

            drawRect(
                color = color,
                topLeft = Offset(
                    cx - bodyW * 0.5f,
                    top
                ),
                size = Size(bodyW, bodyHeight),
            )
        }

        // EMA 9 / EMA 21 remain unchanged.
        if (
            showEma &&
            indicators.ema9Series.size == count &&
            indicators.ema21Series.size == count
        ) {
            val ema9Path = Path()
            val ema21Path = Path()

            for (i in 0 until count) {
                val cx = slotW * i + slotW * 0.5f
                val y9 = priceToY(indicators.ema9Series[i])
                val y21 = priceToY(indicators.ema21Series[i])

                if (i == 0) {
                    ema9Path.moveTo(cx, y9)
                    ema21Path.moveTo(cx, y21)
                } else {
                    ema9Path.lineTo(cx, y9)
                    ema21Path.lineTo(cx, y21)
                }
            }

            drawPath(
                ema21Path,
                color = ema21Color,
                style = Stroke(
                    width = 2.4f,
                    cap = StrokeCap.Round
                ),
            )

            drawPath(
                ema9Path,
                color = ema9Color,
                style = Stroke(
                    width = 2.6f,
                    cap = StrokeCap.Round
                ),
            )
        }

        // Compact SMC status in chart's upper corner.
        if (showSmc) {
            textPaint.color = android.graphics.Color.WHITE
            textPaint.textSize = 13f
            textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD

            val status = result.smcStructure
            nativeCanvas.drawText(
                status,
                5f,
                13f,
                textPaint
            )
        }
    }
}
