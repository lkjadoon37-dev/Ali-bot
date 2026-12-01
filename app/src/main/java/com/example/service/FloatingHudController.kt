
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

  var expanded by remember(settings.hudCompactMode) {
    mutableStateOf(!settings.hudCompactMode)
  }

  val lateWindowEnabled = settings.lateWindow20sTo5sEnabled
  val notificationsEnabled = settings.notificationsEnabled

  // Engine results remain visible even when OCR cannot read live price.
  // Price availability must not gate Indicator, SMC, or Reversal output.
  val result = if (scanStatus.isScanning) latestResult else null

  val activeSignal = result?.signal ?: SignalAction.WAIT
  val activeConfidence = result?.confidencePercent ?: 0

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
      Modifier.widthIn(min = 260.dp, max = 340.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(bg)
        .border(1.2.dp, signalColor.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
        .padding(10.dp)
  ) {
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
              .background(
                if (scanStatus.isScanning) Color(0xFF00E676)
                else Color(0xFFFFB300)
              )
        )

        Spacer(Modifier.width(6.dp))

        Text(
          text = result?.pairName ?: "QUOTEX M1",
          color = Color.White,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 14.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        val notifColor =
          if (notificationsEnabled) Color(0xFF34D399)
          else Color(0xFFF87171)

        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(6.dp))
              .background(
                notifColor.copy(
                  alpha = if (notificationsEnabled) 0.22f else 0.14f
                )
              )
              .border(
                1.dp,
                notifColor.copy(alpha = 0.65f),
                RoundedCornerShape(6.dp)
              )
              .clickable {
                AnalyzerStateHolder.updateSettings(
                  settings.copy(
                    notificationsEnabled = !settings.notificationsEnabled
                  )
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

        val pillColor =
          if (lateWindowEnabled) Color(0xFF38BDF8)
          else Color(0xFF7D8FA8)

        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(6.dp))
              .background(
                pillColor.copy(
                  alpha = if (lateWindowEnabled) 0.22f else 0.10f
                )
              )
              .border(
                1.dp,
                pillColor.copy(alpha = 0.65f),
                RoundedCornerShape(6.dp)
              )
              .clickable {
                AnalyzerStateHolder.updateSettings(
                  settings.copy(
                    lateWindow20sTo5sEnabled = !lateWindowEnabled
                  )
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
          imageVector =
            if (expanded) Icons.Default.ExpandLess
            else Icons.Default.ExpandMore,
          contentDescription = "Toggle HUD details",
          tint = Color(0xFFA9B7CC),
          modifier =
            Modifier.size(20.dp).clickable {
              expanded = !expanded
            },
        )

        Spacer(Modifier.width(6.dp))

        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Hide HUD",
          tint = Color(0xFFA9B7CC),
          modifier =
            Modifier.size(18.dp).clickable {
              onClose()
            },
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Box(
        modifier =
          Modifier.clip(RoundedCornerShape(8.dp))
            .background(signalColor.copy(alpha = 0.18f))
            .border(1.dp, signalColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "${activeSignal.label} $activeConfidence%",
          color = signalColor,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
        )
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text =
            if (result != null && result.currentPrice > 0.0) formatHudPrice(result)
            else if (result != null) "PRICE N/A"
            else if (scanStatus.isScanning) "Scanning..."
            else "Paused",
          color = Color.White,
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 16.sp,
        )

        val tf = result?.timeframeLabel?.takeIf { it.isNotBlank() } ?: "UNKNOWN"
        val cd =
          result?.candleCountdown?.let { " • $it" } ?: ""

        Text(
          text = "$tf$cd",
          color = Color(0xFF38BDF8),
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 12.sp,
        )
      }
    }

    if (expanded) {
      Spacer(Modifier.height(8.dp))
      Box(
        modifier = Modifier.fillMaxWidth()
          .height(1.dp)
          .background(border)
      )
      Spacer(Modifier.height(8.dp))

      val trend = result?.trend ?: TrendDirection.SIDEWAYS

      val trendColor =
        when (trend) {
          TrendDirection.BULLISH -> Color(0xFF00E676)
          TrendDirection.BEARISH -> Color(0xFFFF3D57)
          TrendDirection.SIDEWAYS -> Color(0xFFFFB300)
        }

      HudSectionTitle("MARKET ANALYSIS")

      HudRow(
        label = "Trend",
        value = trend.label,
        valueColor = trendColor,
      )

      HudRow(
        label = "Pattern",
        value = result?.pattern?.displayName ?: "Waiting",
      )

      HudRow(
        label = "EMA 9 / 21",
        value =
          result?.let {
            if (it.indicators.currentEma9 > it.indicators.currentEma21)
              "Bullish"
            else if (it.indicators.currentEma9 < it.indicators.currentEma21)
              "Bearish"
            else "Neutral"
          } ?: "Waiting",
      )

      HudRow(
        label = "RSI 14",
        value = result?.let {
          String.format("%.1f", it.indicators.rsi14)
        } ?: "--",
      )

      HudRow(
        label = "EMA 9 value",
        value = result?.let { String.format("%.6f", it.indicators.currentEma9) } ?: "--",
      )

      HudRow(
        label = "EMA 21 value",
        value = result?.let { String.format("%.6f", it.indicators.currentEma21) } ?: "--",
      )

      HudRow(
        label = "RSI 14 zone",
        value = result?.let {
          when {
            it.indicators.rsi14 >= 70.0 -> "Overbought"
            it.indicators.rsi14 <= 30.0 -> "Oversold"
            it.indicators.rsi14 > 50.0 -> "Bullish side"
            it.indicators.rsi14 < 50.0 -> "Bearish side"
            else -> "Neutral"
          }
        } ?: "Waiting",
      )

      HudRow(
        label = "MACD",
        value =
          result?.let {
            if (it.indicators.macdHistogram > 0) "Bullish"
            else if (it.indicators.macdHistogram < 0) "Bearish"
            else "Neutral"
          } ?: "Waiting",
      )

      HudRow(
        label = "Stochastic K/D",
        value = result?.let {
          String.format("%.1f / %.1f", it.indicators.currentStochasticK, it.indicators.currentStochasticD)
        } ?: "--",
      )

      Spacer(Modifier.height(6.dp))
      HudSectionTitle("THREE INDEPENDENT ENGINE SIGNALS")

      HudRow(
        label = "INDICATOR",
        value = result?.let { "${it.signal.label} • ${it.confidencePercent}%" } ?: "WAIT • --%",
        valueColor = signalTint(result?.signal),
      )
      HudRow(
        label = "Indicator reason",
        value = result?.decisionSummary ?: "Waiting for indicator data",
      )

      HudRow(
        label = "SMC ENGINE",
        value = result?.let { "${it.smcSignal.label} • ${it.smcConfidencePercent}%" } ?: "WAIT • --%",
        valueColor = signalTint(result?.smcSignal),
      )
      HudRow(
        label = "SMC structure",
        value = result?.smcStructure ?: "Waiting for structure",
        valueColor = Color(0xFF38BDF8),
      )
      HudRow(
        label = "SMC reason",
        value = result?.smcDecisionSummary ?: "Waiting for SMC analysis",
      )

      HudRow(
        label = "REVERSAL ENGINE",
        value = result?.let { "${it.reversalSignal.label} • ${it.reversalConfidencePercent}%" } ?: "WAIT • --%",
        valueColor = signalTint(result?.reversalSignal),
      )
      HudRow(
        label = "Reversal phase",
        value = result?.reversalPhase ?: "Waiting for reversal",
        valueColor = Color(0xFFFFCC80),
      )
      HudRow(
        label = "Reversal reason",
        value = result?.reversalSummary ?: "Waiting for reversal analysis",
      )

      Spacer(Modifier.height(6.dp))
      HudSectionTitle("CANDLE REJECTION")

      HudRow(
        label = "Bullish Wick",
        value =
          result?.let {
            if (it.wickRejection.hasBullishLowerWick) "Detected"
            else "Not detected"
          } ?: "Waiting",
        valueColor =
          if (result?.wickRejection?.hasBullishLowerWick == true)
            Color(0xFF00E676)
          else Color(0xFF94A3B8),
      )

      HudRow(
        label = "Bearish Wick",
        value =
          result?.let {
            if (it.wickRejection.hasBearishUpperWick) "Detected"
            else "Not detected"
          } ?: "Waiting",
        valueColor =
          if (result?.wickRejection?.hasBearishUpperWick == true)
            Color(0xFFFF3D57)
          else Color(0xFF94A3B8),
      )

      HudRow(
        label = "Lower Wick %",
        value =
          result?.let {
            "${(it.wickRejection.lowerWickRatio * 100).toInt()}%"
          } ?: "--",
      )

      HudRow(
        label = "Upper Wick %",
        value =
          result?.let {
            "${(it.wickRejection.upperWickRatio * 100).toInt()}%"
          } ?: "--",
      )

      HudRow(
        label = "Rejection",
        value = result?.wickRejection?.statusSummary ?: "Waiting",
      )

      Spacer(Modifier.height(6.dp))
      HudSectionTitle("SMART MONEY CONCEPTS")

      HudRow(
        label = "Structure",
        value = result?.smcStructure ?: "Waiting",
        valueColor = Color(0xFF38BDF8),
      )

      HudRow(
        label = "Liquidity Sweep",
        value = result?.smcLiquiditySweep ?: "None",
      )

      HudRow(
        label = "FVG",
        value =
          result?.let {
            if (it.smcFvgActive) "${it.smcFvgDirection} ACTIVE"
            else "${it.smcFvgDirection} INACTIVE"
          } ?: "Waiting",
        valueColor =
          if (result?.smcFvgActive == true) Color(0xFF38BDF8)
          else Color(0xFF94A3B8),
      )

      HudRow(
        label = "FVG Range",
        value =
          result?.let {
            if (it.smcFvgLowerPrice != null &&
              it.smcFvgUpperPrice != null
            ) {
              "${formatCompactPrice(it.smcFvgLowerPrice)} - ${formatCompactPrice(it.smcFvgUpperPrice)}"
            } else "--"
          } ?: "--",
      )

      HudRow(
        label = "Order Block",
        value =
          result?.let {
            val status =
              if (it.smcOrderBlockRetested) "RETESTED"
              else "ACTIVE"
            "${it.smcOrderBlockDirection} $status"
          } ?: "Waiting",
        valueColor = Color(0xFFFFB300),
      )

      HudRow(
        label = "OB Range",
        value =
          result?.let {
            if (it.smcOrderBlockLowerPrice != null &&
              it.smcOrderBlockUpperPrice != null
            ) {
              "${formatCompactPrice(it.smcOrderBlockLowerPrice)} - ${formatCompactPrice(it.smcOrderBlockUpperPrice)}"
            } else "--"
          } ?: "--",
      )

      HudRow(
        label = "SMC Bull Points",
        value = result?.smcBullishPoints?.toString() ?: "0",
        valueColor = Color(0xFF00E676),
      )

      HudRow(
        label = "SMC Bear Points",
        value = result?.smcBearishPoints?.toString() ?: "0",
        valueColor = Color(0xFFFF3D57),
      )

      HudRow(
        label = "SMC Summary",
        value = result?.smcSummary ?: "Waiting",
      )

      Spacer(Modifier.height(6.dp))
      HudSectionTitle("BUYER / SELLER POWER")

      HudRow(
        label = "Buyers",
        value = result?.let {
          "${it.buyerSellerPower.buyerPercent}%"
        } ?: "--",
        valueColor = Color(0xFF00E676),
      )

      HudRow(
        label = "Sellers",
        value = result?.let {
          "${it.buyerSellerPower.sellerPercent}%"
        } ?: "--",
        valueColor = Color(0xFFFF3D57),
      )

      HudRow(
        label = "Power",
        value = result?.buyerSellerPower?.summary ?: "Waiting",
      )

      Spacer(Modifier.height(6.dp))
      HudSectionTitle("SIGNAL STATUS")

      HudRow(
        label = "Alerts",
        value =
          if (notificationsEnabled)
            "Enabled (Max 1 / candle)"
          else "Muted (OFF)",
        valueColor =
          if (notificationsEnabled) Color(0xFF34D399)
          else Color(0xFFF87171),
      )

      HudRow(
        label = "Decision",
        value = result?.decisionSummary ?: "Waiting for reliable candles",
      )
    }
  }
}

private fun signalTint(signal: SignalAction?): Color =
  when (signal) {
    SignalAction.CALL -> Color(0xFF00E676)
    SignalAction.PUT -> Color(0xFFFF3D57)
    SignalAction.WAIT, null -> Color(0xFFFFB300)
  }

@Composable
private fun HudSectionTitle(title: String) {
  Text(
    text = title,
    color = Color(0xFF38BDF8),
    fontFamily = SpaceGroteskFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 11.sp,
    modifier = Modifier.padding(vertical = 3.dp),
  )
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
      fontSize = 11.sp,
      modifier = Modifier.weight(0.42f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )

    Text(
      text = value,
      color = valueColor,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.SemiBold,
      fontSize = 11.sp,
      modifier = Modifier.weight(0.58f),
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      textAlign = androidx.compose.ui.text.style.TextAlign.End,
    )
  }
}

private fun formatHudPrice(result: SignalAnalysisResult): String {
  val decimals = if (result.currentPrice > 50.0) 3 else 6
  return String.format("%.${decimals}f", result.currentPrice)
}

private fun formatCompactPrice(price: Double): String {
  return String.format("%.5f", price)
}
