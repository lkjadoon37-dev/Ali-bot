package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AnalyzerSettings
import com.example.model.ThemePreference
import com.example.ui.PermissionSnapshot
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupAndSettingsScreen(
  permissions: PermissionSnapshot,
  settings: AnalyzerSettings,
  isScanning: Boolean,
  onRequestScreenCapture: () -> Unit,
  onRequestOverlayPermission: () -> Unit,
  onRequestUsageAccess: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onScanIntervalChange: (Long) -> Unit,
  onCooldownChange: (Int) -> Unit,
  onHudEnabledChange: (Boolean) -> Unit,
  onHudCompactChange: (Boolean) -> Unit,
  onNotificationsEnabledChange: (Boolean) -> Unit,
  onThemeChange: (ThemePreference) -> Unit,
  modifier: Modifier = Modifier,
) {
  val trading = LocalTradingColors.current

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Text(
        text = "Permissions & System Integration",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
      )
    }

    item {
      PermissionCard(
        icon = Icons.Default.Cast,
        title = "Screen Capture (MediaProjection)",
        description =
          "Captures Quotex chart frames via foreground service notification. Granted per live scan session by Android.",
        isGranted = isScanning,
        grantedLabel = "Active Session",
        pendingLabel = "Prompt on Start",
        buttonText = if (isScanning) "Session Active" else "Start Capture Prompt",
        buttonEnabled = !isScanning,
        testTag = "permission_mediaprojection_button",
        onClick = onRequestScreenCapture,
      )
    }

    item {
      PermissionCard(
        icon = Icons.Default.Layers,
        title = "Floating HUD Overlay (SYSTEM_ALERT_WINDOW)",
        description =
          "Displays draggable CALL / PUT / WAIT badge, S/R levels, and confidence % directly over Quotex.",
        isGranted = permissions.overlayGranted,
        grantedLabel = "Granted",
        pendingLabel = "Action Needed",
        buttonText = if (permissions.overlayGranted) "Manage Overlay" else "Grant Overlay",
        buttonEnabled = true,
        testTag = "permission_overlay_button",
        onClick = onRequestOverlayPermission,
      )
    }

    item {
      PermissionCard(
        icon = Icons.Default.Layers,
        title = "Automatic Quotex App Detection (Usage Access)",
        description =
          "Allows the scanner to recognize when Quotex or Chrome is in the foreground and show or hide the floating HUD automatically.",
        isGranted = permissions.usageAccessGranted,
        grantedLabel = "Granted",
        pendingLabel = "Action Needed for Auto HUD",
        buttonText = if (permissions.usageAccessGranted) "Manage Usage Access" else "Grant Usage Access",
        buttonEnabled = true,
        testTag = "permission_usage_access_button",
        onClick = onRequestUsageAccess,
      )
    }

    item {
      PermissionCard(
        icon = Icons.Default.Notifications,
        title = "Trade Signal Alerts (POST_NOTIFICATIONS)",
        description =
          "Delivers high-priority alerts when confirmation strictly exceeds 70%, protected by anti-spam cooldown.",
        isGranted = permissions.notificationsGranted,
        grantedLabel = "Granted",
        pendingLabel = "Action Needed",
        buttonText = if (permissions.notificationsGranted) "Granted" else "Grant Alerts",
        buttonEnabled = !permissions.notificationsGranted,
        testTag = "permission_notifications_button",
        onClick = onRequestNotificationPermission,
      )
    }

    item {
      Spacer(Modifier.height(4.dp))
      Text(
        text = "Analyzer & Anti-Spam Preferences",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
      )
    }

    item {
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, trading.cardBorder),
        tonalElevation = 2.dp,
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          // Scan Interval
          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("Frame Scan Interval", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
              Text(
                text = "${settings.scanIntervalMs} ms",
                fontFamily = JetBrainsMonoFontFamily,
                color = trading.cyanAccent,
              )
            }
            Slider(
              value = settings.scanIntervalMs.toFloat(),
              onValueChange = { onScanIntervalChange(((it / 200f).roundToInt() * 200L).coerceIn(600L, 3000L)) },
              valueRange = 600f..3000f,
              modifier = Modifier.testTag("scan_interval_slider"),
            )
          }

          // Anti-Spam Cooldown
          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("Alert Anti-Spam Cooldown", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
              Text(
                text = "${settings.alertCooldownSeconds} sec",
                fontFamily = JetBrainsMonoFontFamily,
                color = trading.cyanAccent,
              )
            }
            Slider(
              value = settings.alertCooldownSeconds.toFloat(),
              onValueChange = { onCooldownChange(((it / 15f).roundToInt() * 15).coerceIn(15, 180)) },
              valueRange = 15f..180f,
              modifier = Modifier.testTag("cooldown_slider"),
            )
          }

          ToggleRow(
            title = "Auto-show Floating HUD on Scan",
            subtitle = "Opens floating signal overlay automatically when live scan starts",
            checked = settings.hudEnabled,
            testTag = "switch_hud_enabled",
            onCheckedChange = onHudEnabledChange,
          )

          ToggleRow(
            title = "Compact HUD Mode",
            subtitle = "Start floating HUD collapsed to signal badge, pair & price",
            checked = settings.hudCompactMode,
            testTag = "switch_hud_compact",
            onCheckedChange = onHudCompactChange,
          )

          ToggleRow(
            title = "Trade Signal Notifications (>70%)",
            subtitle = "Notify only when CALL or PUT confirmation strictly exceeds 70%",
            checked = settings.notificationsEnabled,
            testTag = "switch_notifications_enabled",
            onCheckedChange = onNotificationsEnabledChange,
          )

          Column {
            Text(
              text = "Appearance Theme",
              style = MaterialTheme.typography.bodyLarge,
              fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              ThemePreference.entries.forEach { pref ->
                FilterChip(
                  selected = settings.themePreference == pref,
                  onClick = { onThemeChange(pref) },
                  label = { Text(pref.label) },
                  modifier = Modifier.testTag("theme_chip_${pref.name.lowercase()}"),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PermissionCard(
  icon: ImageVector,
  title: String,
  description: String,
  isGranted: Boolean,
  grantedLabel: String,
  pendingLabel: String,
  buttonText: String,
  buttonEnabled: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val trading = LocalTradingColors.current
  val statusColor = if (isGranted) trading.callColor else trading.waitColor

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
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
          Icon(imageVector = icon, contentDescription = title, tint = trading.cyanAccent)
          Spacer(Modifier.width(10.dp))
          Text(text = title, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(
            imageVector = if (isGranted) Icons.Default.CheckCircle else Icons.Default.WarningAmber,
            contentDescription = if (isGranted) grantedLabel else pendingLabel,
            tint = statusColor,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (isGranted) grantedLabel else pendingLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = statusColor,
          )
        }
      }

      Spacer(Modifier.height(6.dp))
      Text(
        text = description,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Spacer(Modifier.height(10.dp))
      if (isGranted) {
        OutlinedButton(
          onClick = onClick,
          enabled = buttonEnabled,
          modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
        ) {
          Text(buttonText)
        }
      } else {
        Button(
          onClick = onClick,
          enabled = buttonEnabled,
          modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
        ) {
          Text(buttonText)
        }
      }
    }
  }
}

@Composable
private fun ToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  testTag: String,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
    )
  }
}
