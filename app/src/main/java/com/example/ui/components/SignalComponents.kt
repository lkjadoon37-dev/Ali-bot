
package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.CriterionEvaluation
import com.example.model.PriceZone
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import com.example.model.TrendDirection
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.SpaceGroteskFontFamily

private data class ComponentTradingColors(
  val callColor: Color,
  val callContainer: Color,
  val putColor: Color,
  val putContainer: Color,
  val waitColor: Color,
  val waitContainer: Color,
  val cyanAccent: Color,
  val cardBorder: Color,
)

@Composable
private fun rememberSafeComponentTradingColors(): ComponentTradingColors {
  val current = LocalTradingColors.current
  return ComponentTradingColors(
    callColor = current.callColor,
    callContainer = current.callContainer,
    putColor = current.putColor,
    putContainer = current.putContainer,
    waitColor = current.waitColor,
    waitContainer = current.waitContainer,
    cyanAccent = current.cyanAccent,
    cardBorder = current.cardBorder,
  )
}

@Composable
fun SignalHeroCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val trading = rememberSafeComponentTradingColors()
  val targetColor =
    when (result.signal) {
      SignalAction.CALL -> trading.callColor
      SignalAction.PUT -> trading.putColor
      SignalAction.WAIT -> trading.waitColor
    }
  val containerTint =
    when (result.signal) {
      SignalAction.CALL -> trading.callContainer
      SignalAction.PUT -> trading.putContainer
      SignalAction.WAIT -> trading.waitContainer
    }
  val animatedSignalColor by animateColorAsState(targetColor, label = "signalColor")
  val animatedProgress by
    animateFloatAsState(
      targetValue = (result.confidencePercent / 100f).coerceIn(0f, 1f),
      animationSpec = spring(),
      label = "confidenceArc",
    )

  Surface(
    modifier = modifier.fillMaxWidth().testTag("signal_hero_card"),
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.2.dp, animatedSignalColor.copy(alpha = 0.55f)),
    tonalElevation = 3.dp,
  ) {
    Column(
      modifier =
        Modifier.background(
            Brush.verticalGradient(
              listOf(containerTint.copy(alpha = 0.42f), MaterialTheme.colorScheme.surface)
            )
          )
          .padding(16.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              text = result.pairName,
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            if (result.isOtc) {
              Spacer(Modifier.width(8.dp))
              PillBadge(
                text = "OTC",
                color = trading.cyanAccent,
                background = trading.cyanAccent.copy(alpha = 0.14f),
              )
            }
          }
          Spacer(Modifier.height(3.dp))
          Text(
            text = "${result.mode.label} • ${result.timeframeLabel}" +
              (result.candleCountdown?.let { " • Timer $it" } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = formatPrice(result.currentPrice),
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = if (result.priceIsNormalizedFallback) "Normalized scale" else "OCR scale locked",
            style = MaterialTheme.typography.labelSmall,
            color =
              if (result.priceIsNormalizedFallback) trading.waitColor
              else trading.cyanAccent,
          )
        }
      }

      Spacer(Modifier.height(14.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(
            modifier = Modifier.size(72.dp).testTag("confidence_gauge"),
            contentAlignment = Alignment.Center,
          ) {
            val trackColor = MaterialTheme.colorScheme.surfaceVariant
            Canvas(modifier = Modifier.size(72.dp)) {
              val strokeW = 7.dp.toPx()
              drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
              )
              drawArc(
                color = animatedSignalColor,
                startAngle = -90f,
                sweepAngle = animatedProgress * 360f,
                useCenter = false,
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
              )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(
                text = "${result.confidencePercent}%",
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = animatedSignalColor,
              )
              Text(
                text = ">70%",
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }

          Spacer(Modifier.width(14.dp))

          Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                modifier =
                  Modifier.testTag("signal_badge_${result.signal.name.lowercase()}")
                    .clip(RoundedCornerShape(10.dp))
                    .background(animatedSignalColor.copy(alpha = 0.18f))
                    .border(1.2.dp, animatedSignalColor, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
              ) {
                Text(
                  text = result.signal.label,
                  fontFamily = SpaceGroteskFontFamily,
                  fontWeight = FontWeight.Bold,
                  fontSize = 18.sp,
                  color = animatedSignalColor,
                )
              }
              Spacer(Modifier.width(8.dp))
              TrendChip(trend = result.trend)
            }

            Spacer(Modifier.height(6.dp))
            Text(
              text = "Pattern: ${result.pattern.displayName}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.Medium,
            )
          }
        }
      }

      Spacer(Modifier.height(12.dp))

      Box(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .padding(11.dp)
      ) {
        Row(verticalAlignment = Alignment.Top) {
          Icon(
            imageVector =
              when (result.signal) {
                SignalAction.WAIT -> Icons.Default.PauseCircle
                else -> Icons.Default.CheckCircle
              },
            contentDescription = "Signal decision status",
            tint = animatedSignalColor,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = result.decisionSummary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }
  }
}

@Composable
private fun TrendChip(trend: TrendDirection) {
  val trading = rememberSafeComponentTradingColors()
  val (color, icon) =
    when (trend) {
      TrendDirection.BULLISH -> trading.callColor to Icons.AutoMirrored.Filled.TrendingUp
      TrendDirection.BEARISH -> trading.putColor to Icons.AutoMirrored.Filled.TrendingDown
      TrendDirection.SIDEWAYS -> trading.waitColor to Icons.AutoMirrored.Filled.TrendingFlat
    }

  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(8.dp))
        .background(color.copy(alpha = 0.14f))
        .padding(horizontal = 8.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(imageVector = icon, contentDescription = trend.label, tint = color, modifier = Modifier.size(15.dp))
    Spacer(Modifier.width(4.dp))
    Text(
      text = trend.label,
      fontFamily = JetBrainsMonoFontFamily,
      fontSize = 11.sp,
      fontWeight = FontWeight.SemiBold,
      color = color,
    )
  }
}

@Composable
fun SupportResistanceCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val trading = rememberSafeComponentTradingColors()
  val sr = result.srSummary

  Surface(
    modifier = modifier.fillMaxWidth().testTag("sr_zones_card"),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, trading.cardBorder),
    tonalElevation = 2.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Text(
        text = "Support, Resistance & Wick Rejection",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Spacer(Modifier.height(10.dp))

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ZoneTile(
          title = "Imm. Resistance",
          zone = sr.immediateResistance,
          accent = Color(0xFFFDA4AF),
          referencePrice = result.currentPrice,
          modifier = Modifier.weight(1f),
        )
        ZoneTile(
          title = "Strong Resistance",
          zone = sr.strongResistance,
          accent = trading.putColor,
          referencePrice = result.currentPrice,
          modifier = Modifier.weight(1f),
        )
      }

      Spacer(Modifier.height(10.dp))

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ZoneTile(
          title = "Imm. Support",
          zone = sr.immediateSupport,
          accent = Color(0xFF5EEAD4),
          referencePrice = result.currentPrice,
          modifier = Modifier.weight(1f),
        )
        ZoneTile(
          title = "Strong Support",
          zone = sr.strongSupport,
          accent = trading.callColor,
          referencePrice = result.currentPrice,
          modifier = Modifier.weight(1f),
        )
      }

      Spacer(Modifier.height(10.dp))
      val wickActive =
        result.wickRejection.hasBullishLowerWick || result.wickRejection.hasBearishUpperWick
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
              if (wickActive) trading.cyanAccent.copy(alpha = 0.12f)
              else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = if (wickActive) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
          contentDescription = "Wick rejection status",
          tint = if (wickActive) trading.cyanAccent else trading.waitColor,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = result.wickRejection.statusSummary,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

@Composable
private fun ZoneTile(
  title: String,
  zone: PriceZone?,
  accent: Color,
  referencePrice: Double,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        .padding(10.dp)
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    Text(
      text = zone?.let { formatPrice(it.price, referencePrice) } ?: "—",
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 14.sp,
      color = accent,
    )
    Text(
      text = zone?.let { "${it.touchCount} touches" } ?: "None in view",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
fun SmartMoneyEngineCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val signalColor = when (result.smcSignal) {
    SignalAction.CALL -> Color(0xFF00C853)
    SignalAction.PUT -> Color(0xFFFF5252)
    SignalAction.WAIT -> Color(0xFFFFB300)
  }
  Surface(
    modifier = modifier.fillMaxWidth().testTag("smc_engine_card"),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, signalColor.copy(alpha = 0.55f)),
    tonalElevation = 2.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "INDEPENDENT SMC ENGINE",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "${result.smcSignal.label}  ${result.smcConfidencePercent}%",
          color = signalColor,
          fontWeight = FontWeight.Bold,
          fontFamily = JetBrainsMonoFontFamily,
        )
      }
      Spacer(Modifier.height(8.dp))
      Text(result.smcSummary, color = MaterialTheme.colorScheme.onSurface)
      Spacer(Modifier.height(8.dp))
      Text("Structure: ${result.smcStructure}", color = MaterialTheme.colorScheme.onSurface)
      Text("Liquidity: ${result.smcLiquiditySweep}", color = MaterialTheme.colorScheme.onSurface)
      Text(
        "FVG: ${result.smcFvgDirection} ${if (result.smcFvgActive) "ACTIVE" else "INACTIVE"}",
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        "Order Block: ${result.smcOrderBlockDirection} ${if (result.smcOrderBlockRetested) "RETESTED" else "NOT RETESTED"}",
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        "SMC points — Bull ${result.smcBullishPoints} : Bear ${result.smcBearishPoints}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = JetBrainsMonoFontFamily,
        style = MaterialTheme.typography.labelMedium,
      )
    }
  }
}

@Composable
fun ConfirmationCriteriaCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val trading = rememberSafeComponentTradingColors()

  Surface(
    modifier = modifier.fillMaxWidth().testTag("confirmation_criteria_card"),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, trading.cardBorder),
    tonalElevation = 2.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "8-Factor Confirmation Matrix",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = "${result.confidencePercent}% / 100%",
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
          color =
            if (result.confidencePercent > 70) trading.callColor else trading.waitColor,
        )
      }

      Spacer(Modifier.height(10.dp))

      result.criteria.forEachIndexed { idx, criterion ->
        CriterionRow(criterion = criterion)
        if (idx < result.criteria.lastIndex) {
          Spacer(Modifier.height(8.dp))
        }
      }
    }
  }
}

@Composable
private fun CriterionRow(criterion: CriterionEvaluation) {
  val trading = rememberSafeComponentTradingColors()
  val color =
    if (criterion.passed) trading.callColor else MaterialTheme.colorScheme.onSurfaceVariant
  val progress = (criterion.scoreEarned.toFloat() / criterion.maxScore.coerceAtLeast(1)).coerceIn(0f, 1f)

  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
        .padding(horizontal = 10.dp, vertical = 8.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
        Icon(
          imageVector =
            if (criterion.passed) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline,
          contentDescription = criterion.name,
          tint = color,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
          Text(
            text = criterion.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = criterion.detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      Text(
        text = "${criterion.scoreEarned}/${criterion.maxScore}",
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        color = color,
      )
    }

    Spacer(Modifier.height(6.dp))
    LinearProgressIndicator(
      progress = { progress },
      modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
      color = if (criterion.passed) trading.callColor else trading.waitColor,
      trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
    )
  }
}


@Composable
fun ReversalDetectionCard(
  result: SignalAnalysisResult,
  modifier: Modifier = Modifier,
) {
  val signalColor = when (result.reversalSignal) {
    SignalAction.CALL -> Color(0xFF00C853)
    SignalAction.PUT -> Color(0xFFFF5252)
    SignalAction.WAIT -> Color(0xFFFFB300)
  }
  Surface(
    modifier = modifier.fillMaxWidth().testTag("reversal_engine_card"),
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, signalColor.copy(alpha = 0.55f)),
    tonalElevation = 2.dp,
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "INDEPENDENT REVERSAL ENGINE",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "${result.reversalSignal.label}  ${result.reversalConfidencePercent}%",
          color = signalColor,
          fontWeight = FontWeight.Bold,
          fontFamily = JetBrainsMonoFontFamily,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = result.reversalPhase,
        color = signalColor,
        fontWeight = FontWeight.Bold,
      )
      Text(result.reversalSummary, color = MaterialTheme.colorScheme.onSurface)
      result.reversalEvidence.forEach { item ->
        Text("• $item", color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodySmall)
      }
      if (result.reversalSignal != SignalAction.WAIT) {
        Text(
          "Strength score is not a guaranteed win probability.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
  }
}

@Composable
fun PillBadge(
  text: String,
  color: Color,
  background: Color,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .clip(RoundedCornerShape(6.dp))
        .background(background)
        .padding(horizontal = 7.dp, vertical = 2.dp)
  ) {
    Text(
      text = text,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Bold,
      fontSize = 10.sp,
      color = color,
    )
  }
}

fun formatPrice(price: Double, reference: Double = price): String {
  val decimals = if (reference > 50.0) 3 else 5
  return String.format("%.${decimals}f", price)
}
