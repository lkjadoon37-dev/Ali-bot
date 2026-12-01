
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
          text = "M1 Candles & Indicator Overlay",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "${result.candles.size} total • ${result.candles.takeLast(60).size} shown",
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
      }

      Spacer(Modifier.height(12.dp))

      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(236.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(trading.chartBackground)
          .border(1.dp, trading.cardBorder, RoundedCornerShape(14.dp))
          .padding(horizontal = 8.dp, vertical = 10.dp)
      ) {
        CandlestickChartCanvas(
          result = result,
          showEma = showEma,
          showSrLevels = showSrLevels,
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
      .border(1.dp, borderColor, RoundedCornerShape(20.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(
          if (active) dotColor
          else MaterialTheme.colorScheme.onSurfaceVariant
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
  modifier: Modifier = Modifier,
) {
  // Keep the latest 60 completed candles readable on a phone-width chart.
  // The full history remains available to both analysis engines.
  val candles = result.candles.takeLast(60)
  if (candles.isEmpty()) return

  val indicators = result.indicators
  val visibleEma9 = indicators.ema9Series.takeLast(candles.size)
  val visibleEma21 = indicators.ema21Series.takeLast(candles.size)
  val sr = result.srSummary

  val callColor = Color(0xFF00E676)
  val putColor = Color(0xFFFF3D57)
  val ema9Color = Color(0xFF38BDF8)
  val ema21Color = Color(0xFFFFB300)

  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val priceAreaBottom = h - 8f

    val allPrices = buildList {
      candles.forEach {
        add(it.high)
        add(it.low)
      }

      if (showEma) {
        addAll(visibleEma9)
        addAll(visibleEma21)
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

    fun priceToY(price: Double): Float {
      val normalized = ((price - minP) / totalSpan).toFloat()
      return priceAreaBottom - normalized * (priceAreaBottom - 8f)
    }

    // Horizontal grid lines
    val gridColor = Color(0xFF1E293B)

    for (i in 0..4) {
      val gy = 8f + (priceAreaBottom - 8f) * (i / 4f)
      drawLine(
        color = gridColor,
        start = Offset(0f, gy),
        end = Offset(w, gy),
        strokeWidth = 1f,
      )
    }

    val count = candles.size
    val slotW = w / count.coerceAtLeast(1)
    val bodyW = (slotW * 0.56f).coerceIn(4f, 18f)

    // Support and Resistance zones
    if (showSrLevels) {
      val dashEffect = PathEffect.dashPathEffect(
        floatArrayOf(10f, 8f),
        0f,
      )

      sr.strongSupport?.let { zone ->
        val y = priceToY(zone.price)

        drawRect(
          color = callColor.copy(alpha = 0.09f),
          topLeft = Offset(0f, y - 5f),
          size = Size(w, 10f),
        )

        drawLine(
          color = callColor.copy(alpha = 0.85f),
          start = Offset(0f, y),
          end = Offset(w, y),
          strokeWidth = 2f,
        )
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

        drawLine(
          color = putColor.copy(alpha = 0.85f),
          start = Offset(0f, y),
          end = Offset(w, y),
          strokeWidth = 2f,
        )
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

    // Candlesticks only — no volume bars
    candles.forEachIndexed { index, candle ->
      val cx = slotW * index + slotW * 0.5f
      val color = if (candle.isBullish) callColor else putColor

      val yHigh = priceToY(candle.high)
      val yLow = priceToY(candle.low)
      val yOpen = priceToY(candle.open)
      val yClose = priceToY(candle.close)

      // Wick
      drawLine(
        color = color,
        start = Offset(cx, yHigh),
        end = Offset(cx, yLow),
        strokeWidth = 2.2f,
        cap = StrokeCap.Round,
      )

      // Candle body
      val top = minOf(yOpen, yClose)
      val bodyHeight = (maxOf(yOpen, yClose) - top)
        .coerceAtLeast(2.5f)

      drawRect(
        color = color,
        topLeft = Offset(cx - bodyW * 0.5f, top),
        size = Size(bodyW, bodyHeight),
      )
    }

    // EMA 9 and EMA 21
    if (
      showEma &&
      visibleEma9.size == count &&
      visibleEma21.size == count
    ) {
      val ema9Path = Path()
      val ema21Path = Path()

      for (i in 0 until count) {
        val cx = slotW * i + slotW * 0.5f
        val y9 = priceToY(visibleEma9[i])
        val y21 = priceToY(visibleEma21[i])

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
        style = Stroke(width = 2.4f, cap = StrokeCap.Round),
      )

      drawPath(
        ema9Path,
        color = ema9Color,
        style = Stroke(width = 2.6f, cap = StrokeCap.Round),
      )
    }
  }
}
