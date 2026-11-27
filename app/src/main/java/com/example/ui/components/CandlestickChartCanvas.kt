package com.example.ui.components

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SignalAnalysisResult
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CandlestickChartCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val trading = LocalTradingColors.current
  var showEma by remember { mutableStateOf(true) }
  var showBollinger by remember { mutableStateOf(true) }
  var showSrLevels by remember { mutableStateOf(true) }

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 2.dp,
    border = androidx.compose.foundation.BorderStroke(1.dp, trading.cardBorder),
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
          label = "Bollinger (20,2)",
          dotColor = Color(0xFFA78BFA),
          active = showBollinger,
          testTag = "toggle_bb_chip",
          onClick = { showBollinger = !showBollinger },
        )
        OverlayToggleChip(
          label = "S/R Zones",
          dotColor = trading.callColor,
          active = showSrLevels,
          testTag = "toggle_sr_chip",
          onClick = { showSrLevels = !showSrLevels },
        )
      }

      Spacer(Modifier.height(12.dp))

      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(236.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(trading.chartBackground)
            .border(1.dp, trading.cardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp)
      ) {
        CandlestickChartCanvas(
          result = result,
          showEma = showEma,
          showBollinger = showBollinger,
          showSrLevels = showSrLevels,
          modifier = Modifier.fillMaxSize().testTag("candlestick_chart_canvas"),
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
  val bg =
    if (active) dotColor.copy(alpha = 0.16f)
    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
  val borderColor =
    if (active) dotColor.copy(alpha = 0.7f)
    else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)

  Row(
    modifier =
      Modifier.testTag(testTag)
        .clip(RoundedCornerShape(20.dp))
        .background(bg)
        .border(1.dp, borderColor, RoundedCornerShape(20.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier =
        Modifier.size(7.dp)
          .clip(CircleShape)
          .background(if (active) dotColor else MaterialTheme.colorScheme.onSurfaceVariant)
    )
    Spacer(Modifier.width(6.dp))
    Text(
      text = label,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 11.sp,
      fontWeight = FontWeight.Medium,
      color =
        if (active) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun CandlestickChartCanvas(
  result: SignalAnalysisResult,
  showEma: Boolean,
  showBollinger: Boolean,
  showSrLevels: Boolean,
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
  val bbEdgeColor = Color(0xFFA78BFA)
  val bbMidColor = Color(0xFFC4B5FD)

  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val priceAreaBottom = h * 0.80f
    val volumeAreaTop = h * 0.84f
    val volumeHeight = (h - volumeAreaTop).coerceAtLeast(12f)

    val allPrices = buildList {
      candles.forEach {
        add(it.high)
        add(it.low)
      }
      if (showBollinger) {
        addAll(indicators.bbUpperSeries)
        addAll(indicators.bbLowerSeries)
      }
      if (showSrLevels) {
        sr.immediateSupport?.let { add(it.price) }
        sr.strongSupport?.let { add(it.price) }
        sr.immediateResistance?.let { add(it.price) }
        sr.strongResistance?.let { add(it.price) }
      }
    }

    val rawMin = allPrices.minOrNull() ?: 0.0
    val rawMax = allPrices.maxOrNull() ?: 1.0
    val span = (rawMax - rawMin).coerceAtLeast(1e-6)
    val minP = rawMin - span * 0.08
    val maxP = rawMax + span * 0.08
    val totalSpan = (maxP - minP).coerceAtLeast(1e-6)

    fun priceToY(p: Double): Float {
      val norm = ((p - minP) / totalSpan).toFloat()
      return priceAreaBottom - norm * (priceAreaBottom - 8f)
    }

    // Subtle horizontal gridlines
    val gridColor = Color(0xFF1E293B)
    for (i in 0..4) {
      val gy = 8f + (priceAreaBottom - 8f) * (i / 4f)
      drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
    }

    val count = candles.size
    val slotW = w / count.coerceAtLeast(1)
    val bodyW = (slotW * 0.56f).coerceIn(4f, 18f)

    // Support & Resistance Zones
    if (showSrLevels) {
      val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
      sr.strongSupport?.let { zone ->
        val y = priceToY(zone.price)
        drawRect(
          color = callColor.copy(alpha = 0.09f),
          topLeft = Offset(0f, y - 5f),
          size = Size(w, 10f),
        )
        drawLine(callColor.copy(alpha = 0.85f), Offset(0f, y), Offset(w, y), strokeWidth = 2f)
      }
      sr.immediateSupport?.let { zone ->
        val y = priceToY(zone.price)
        drawLine(
          color = Color(0xFF5EEAD4).copy(alpha = 0.75f),
          start = Offset(0f, y),
          end = Offset(w, y),
          strokeWidth = 1.5f,
          pathEffect = dashEffect,
        )
      }
      sr.strongResistance?.let { zone ->
        val y = priceToY(zone.price)
        drawRect(
          color = putColor.copy(alpha = 0.09f),
          topLeft = Offset(0f, y - 5f),
          size = Size(w, 10f),
        )
        drawLine(putColor.copy(alpha = 0.85f), Offset(0f, y), Offset(w, y), strokeWidth = 2f)
      }
      sr.immediateResistance?.let { zone ->
        val y = priceToY(zone.price)
        drawLine(
          color = Color(0xFFFDA4AF).copy(alpha = 0.75f),
          start = Offset(0f, y),
          end = Offset(w, y),
          strokeWidth = 1.5f,
          pathEffect = dashEffect,
        )
      }
    }

    // Bollinger Bands
    if (showBollinger && indicators.bbUpperSeries.size == count) {
      val upperPath = Path()
      val middlePath = Path()
      val lowerPath = Path()
      for (i in 0 until count) {
        val cx = slotW * i + slotW * 0.5f
        val uy = priceToY(indicators.bbUpperSeries[i])
        val my = priceToY(indicators.bbMiddleSeries[i])
        val ly = priceToY(indicators.bbLowerSeries[i])
        if (i == 0) {
          upperPath.moveTo(cx, uy)
          middlePath.moveTo(cx, my)
          lowerPath.moveTo(cx, ly)
        } else {
          upperPath.lineTo(cx, uy)
          middlePath.lineTo(cx, my)
          lowerPath.lineTo(cx, ly)
        }
      }
      drawPath(upperPath, color = bbEdgeColor.copy(alpha = 0.65f), style = Stroke(width = 1.6f))
      drawPath(lowerPath, color = bbEdgeColor.copy(alpha = 0.65f), style = Stroke(width = 1.6f))
      drawPath(
        middlePath,
        color = bbMidColor.copy(alpha = 0.85f),
        style =
          Stroke(
            width = 1.8f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
          ),
      )
    }

    // Candlesticks + Volume
    val maxVol = candles.maxOfOrNull { it.volume }?.coerceAtLeast(1.0) ?: 1.0
    candles.forEachIndexed { idx, c ->
      val cx = slotW * idx + slotW * 0.5f
      val color = if (c.isBullish) callColor else putColor

      val yHigh = priceToY(c.high)
      val yLow = priceToY(c.low)
      val yOpen = priceToY(c.open)
      val yClose = priceToY(c.close)

      // Wick
      drawLine(
        color = color,
        start = Offset(cx, yHigh),
        end = Offset(cx, yLow),
        strokeWidth = 2.2f,
        cap = StrokeCap.Round,
      )

      // Body
      val top = minOf(yOpen, yClose)
      val bodyHeight = (maxOf(yOpen, yClose) - top).coerceAtLeast(2.5f)
      drawRect(
        color = color,
        topLeft = Offset(cx - bodyW * 0.5f, top),
        size = Size(bodyW, bodyHeight),
      )

      // Volume bar
      val vH = ((c.volume / maxVol) * volumeHeight).toFloat().coerceAtLeast(3f)
      drawRect(
        color = color.copy(alpha = 0.45f),
        topLeft = Offset(cx - bodyW * 0.42f, h - vH),
        size = Size(bodyW * 0.84f, vH),
      )
    }

    // EMA 9 and EMA 21
    if (showEma && indicators.ema9Series.size == count && indicators.ema21Series.size == count) {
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
      drawPath(ema21Path, color = ema21Color, style = Stroke(width = 2.4f, cap = StrokeCap.Round))
      drawPath(ema9Path, color = ema9Color, style = Stroke(width = 2.6f, cap = StrokeCap.Round))
    }
  }
}
