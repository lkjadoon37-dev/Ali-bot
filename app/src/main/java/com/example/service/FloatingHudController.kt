package com.example.service

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AnalyzerStateHolder
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import com.example.model.TrendDirection
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily

@Composable
fun FloatingHudContent(
  onClose: () -> Unit,
  onStopScan: () -> Unit,
) {
  val latestResult by AnalyzerStateHolder.latestResult.collectAsState()
  val settings by AnalyzerStateHolder.settings.collectAsState()
  val scanStatus by AnalyzerStateHolder.scanStatus.collectAsState()
  var expanded by remember(settings.hudCompactMode) { mutableStateOf(!settings.hudCompactMode) }
  val lateWindowEnabled = settings.lateWindow20sTo5sEnabled
  val notificationsEnabled = settings.notificationsEnabled

  val hasValidLiveData = scanStatus.isScanning && latestResult != null && (latestResult?.currentPrice ?: 0.0) > 0.0
  val activeSignal = if (hasValidLiveData) latestResult?.signal else SignalAction.WAIT
  val activeConfidence = if (hasValidLiveData) (latestResult?.confidencePercent ?: 0) else 0

  val bg = Color(0xEC0C111C)
  val border = Color(0xFF28354C)
  val signalColor =
    when (activeSignal) {
      SignalAction.CALL -> Color(0xFF00E676)
      SignalAction.PUT -> Color(0xFFFF3D57)
      else -> Color(0xFFFFB300)
    }

  Column(
    modifier =
      Modifier.widthIn(min = 248.dp, max = 316.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(bg)
        .border(1.2.dp, signalColor.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
        .padding(10.dp)
  ) {
    // Top Header Bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Default.DragIndicator,
          contentDescription = "Drag HUD",
          tint = Color(0xFF7D8FA8),
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Box(
          modifier =
            Modifier.size(8.dp)
              .clip(CircleShape)
              .background(if (scanStatus.isScanning) Color(0xFF00E676) else Color(0xFFFFB300))
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = if (hasValidLiveData) (latestResult?.pairName ?: "QUOTEX M1") else "QUOTEX M1",
          color = Color.White,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        val notifColor = if (notificationsEnabled) Color(0xFF34D399) else Color(0xFFF87171)
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(6.dp))
              .background(notifColor.copy(alpha = if (notificationsEnabled) 0.22f else 0.14f))
              .border(1.dp, notifColor.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
              .clickable {
                AnalyzerStateHolder.updateSettings(
                  settings.copy(notificationsEnabled = !settings.notificationsEnabled)
                )
              }
              .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = if (notificationsEnabled) "NOTIF ON" else "NOTIF OFF",
            color = notifColor,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 9.sp,
          )
        }
        Spacer(Modifier.width(5.dp))
        val pillColor = if (lateWindowEnabled) Color(0xFF38BDF8) else Color(0xFF7D8FA8)
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(6.dp))
              .background(pillColor.copy(alpha = if (lateWindowEnabled) 0.22f else 0.10f))
              .border(1.dp, pillColor.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
              .clickable {
                AnalyzerStateHolder.updateSettings(
                  settings.copy(lateWindow20sTo5sEnabled = !lateWindowEnabled)
                )
              }
              .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = if (lateWindowEnabled) "20s-5s ON" else "20s-5s",
            color = pillColor,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 9.sp,
          )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
          imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = "Toggle HUD details",
          tint = Color(0xFFA9B7CC),
          modifier = Modifier.size(20.dp).clickable { expanded = !expanded },
        )
        Spacer(Modifier.width(6.dp))
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Hide HUD",
          tint = Color(0xFFA9B7CC),
          modifier = Modifier.size(18.dp).clickable { onClose() },
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    // Signal Badge + Confidence + Price Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val signalLabel = activeSignal?.label ?: "WAIT"
      Box(
        modifier =
          Modifier.clip(RoundedCornerShape(8.dp))
            .background(signalColor.copy(alpha = 0.18f))
            .border(1.dp, signalColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "$signalLabel $activeConfidence%",
          color = signalColor,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
        )
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text =
            if (hasValidLiveData && latestResult != null) {
              formatHudPrice(latestResult!!)
            } else if (scanStatus.isScanning) {
              "Scanning..."
            } else {
              "Paused"
            },
          color = Color.White,
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 13.sp,
        )
        val tf = latestResult?.timeframeLabel ?: "M1"
        val cd = if (hasValidLiveData) (latestResult?.candleCountdown?.let { " • $it" } ?: "") else ""
        Text(
          text = "$tf$cd",
          color = Color(0xFF38BDF8),
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
        )
      }
    }

    if (expanded) {
      Spacer(Modifier.height(8.dp))
      Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(border))
      Spacer(Modifier.height(8.dp))

      val trend = if (hasValidLiveData) (latestResult?.trend ?: TrendDirection.SIDEWAYS) else TrendDirection.SIDEWAYS
      val trendColor =
        when (trend) {
          TrendDirection.BULLISH -> Color(0xFF00E676)
          TrendDirection.BEARISH -> Color(0xFFFF3D57)
          TrendDirection.SIDEWAYS -> Color(0xFFFFB300)
        }

      HudRow(label = "Trend", value = trend.label, valueColor = trendColor)
      HudRow(
        label = "Alerts",
        value = if (notificationsEnabled) "Enabled (Max 1 / candle)" else "Muted (OFF)",
        valueColor = if (notificationsEnabled) Color(0xFF34D399) else Color(0xFFF87171),
      )
    }
  }
}

@Composable
private fun HudRow(
  label: String,
  value: String,
  valueColor: Color = Color.White,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      color = Color(0xFF94A3B8),
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 10.sp,
    )
    Text(
      text = value,
      color = valueColor,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 10.sp,
    )
  }
}

private fun formatHudPrice(result: SignalAnalysisResult): String {
  val decimals = if (result.currentPrice > 50.0) 3 else 5
  return String.format("%.${decimals}f", result.currentPrice)
}
