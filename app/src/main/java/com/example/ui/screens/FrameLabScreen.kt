package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.SampleScenarioType
import com.example.model.SignalAnalysisResult
import com.example.ui.components.ConfirmationCriteriaCard
import com.example.ui.components.PillBadge
import com.example.ui.components.SignalHeroCard
import com.example.ui.components.SupportResistanceCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors

@Composable
fun FrameLabScreen(
  latestResult: SignalAnalysisResult?,
  isAnalyzing: Boolean,
  onPickScreenshot: () -> Unit,
  onRunScenario: (SampleScenarioType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val trading = LocalTradingColors.current

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Surface(
        modifier = Modifier.fillMaxWidth(),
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
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Captured Screenshot & Frame Lab",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Spacer(Modifier.height(3.dp))
              Text(
                text =
                  "Tests the exact ML Kit OCR + Candlestick Vision + >70% TA pipeline on screenshots or synthetic Quotex M1 frames.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (isAnalyzing) {
              Spacer(Modifier.width(10.dp))
              CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
            }
          }

          Spacer(Modifier.height(12.dp))

          Button(
            onClick = onPickScreenshot,
            enabled = !isAnalyzing,
            modifier =
              Modifier.fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("pick_screenshot_button"),
            shape = RoundedCornerShape(12.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = trading.cyanAccent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
          ) {
            Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Pick Screenshot")
            Spacer(Modifier.width(8.dp))
            Text("Analyze Captured Chart Image (Photo Picker)")
          }
        }
      }
    }

    item {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, trading.cardBorder),
        tonalElevation = 2.dp,
      ) {
        Column(modifier = Modifier.padding(14.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Default.AutoAwesome,
              contentDescription = "Sample Scenarios",
              tint = trading.cyanAccent,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text = "Built-in M1 Verification Scenarios",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          Spacer(Modifier.height(10.dp))

          SampleScenarioType.entries.forEachIndexed { idx, scenario ->
            ScenarioRowCard(
              scenario = scenario,
              enabled = !isAnalyzing,
              onClick = { onRunScenario(scenario) },
            )
            if (idx < SampleScenarioType.entries.lastIndex) {
              Spacer(Modifier.height(8.dp))
            }
          }
        }
      }
    }

    if (latestResult?.previewBitmap != null) {
      item {
        Surface(
          modifier = Modifier.fillMaxWidth().testTag("analyzed_frame_preview_card"),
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
                text = "Scanned Frame Input",
                style = MaterialTheme.typography.titleMedium,
              )
              PillBadge(
                text = "OCR ${(latestResult.ocrClarityScore * 100).toInt()}%",
                color =
                  if (latestResult.ocrClarityScore >= 0.55) trading.callColor
                  else trading.waitColor,
                background =
                  (if (latestResult.ocrClarityScore >= 0.55) trading.callColor else trading.waitColor)
                    .copy(alpha = 0.16f),
              )
            }
            Spacer(Modifier.height(10.dp))
            Image(
              bitmap = latestResult.previewBitmap.asImageBitmap(),
              contentDescription = "Analyzed chart frame preview",
              contentScale = ContentScale.FillWidth,
              modifier =
                Modifier.fillMaxWidth()
                  .aspectRatio(
                    (latestResult.previewBitmap.width.toFloat() /
                        latestResult.previewBitmap.height.coerceAtLeast(1))
                      .coerceIn(0.6f, 2.2f)
                  )
                  .clip(RoundedCornerShape(12.dp)),
            )
          }
        }
      }
    }

    if (latestResult != null) {
      item { SignalHeroCard(result = latestResult) }
      item { SupportResistanceCard(result = latestResult) }
      item { ConfirmationCriteriaCard(result = latestResult) }
    }
  }
}

@Composable
private fun ScenarioRowCard(
  scenario: SampleScenarioType,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val trading = LocalTradingColors.current
  val accent =
    when (scenario) {
      SampleScenarioType.BULLISH_SUPPORT_BOUNCE -> trading.callColor
      SampleScenarioType.BEARISH_RESISTANCE_REJECT -> trading.putColor
      SampleScenarioType.CHOPPY_SIDEWAYS_WAIT -> trading.waitColor
      SampleScenarioType.OCR_MISSING_LABELS_FALLBACK -> trading.cyanAccent
    }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .minimumInteractiveComponentSize()
        .testTag("scenario_${scenario.name.lowercase()}")
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        .clickable(enabled = enabled, onClick = onClick)
        .padding(12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = scenario.title,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = scenario.pair,
          fontFamily = JetBrainsMonoFontFamily,
          style = MaterialTheme.typography.labelSmall,
          color = accent,
        )
      }
      Spacer(Modifier.height(3.dp))
      Text(
        text = scenario.subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Spacer(Modifier.width(10.dp))
    Box(
      modifier =
        Modifier.clip(RoundedCornerShape(8.dp))
          .background(accent.copy(alpha = 0.16f))
          .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
      Text(
        text = "Run",
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelMedium,
        color = accent,
      )
    }
  }
}
