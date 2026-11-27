package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.SignalAction
import com.example.model.SignalLogEntry
import com.example.ui.components.PillBadge
import com.example.ui.components.formatPrice
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SignalsHistoryScreen(
  history: List<SignalLogEntry>,
  onClearHistory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val trading = LocalTradingColors.current
  var filter by remember { mutableStateOf<SignalAction?>(null) }

  val filtered =
    remember(history, filter) {
      if (filter == null) history else history.filter { it.signal == filter }
    }

  Column(modifier = modifier.fillMaxSize()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = filter == null,
          onClick = { filter = null },
          label = { Text("All (${history.size})") },
          modifier = Modifier.testTag("filter_all_chip"),
        )
        SignalAction.entries.forEach { action ->
          FilterChip(
            selected = filter == action,
            onClick = { filter = if (filter == action) null else action },
            label = { Text(action.label) },
            modifier = Modifier.testTag("filter_${action.name.lowercase()}_chip"),
          )
        }
      }

      if (history.isNotEmpty()) {
        IconButton(
          onClick = onClearHistory,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("clear_history_button"),
        ) {
          Icon(
            imageVector = Icons.Default.DeleteOutline,
            contentDescription = "Clear signal history",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (filtered.isEmpty()) {
      BoxEmptyHistory(trading.cardBorder)
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(filtered, key = { it.id }) { entry ->
          SignalLogCard(entry = entry)
        }
      }
    }
  }
}

@Composable
private fun BoxEmptyHistory(borderColor: androidx.compose.ui.graphics.Color) {
  Column(
    modifier = Modifier.fillMaxSize().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(18.dp),
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, borderColor),
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Icon(
          imageVector = Icons.Default.History,
          contentDescription = "No signals logged",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(38.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("No Signals Logged Yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Live scan evaluations and Frame Lab results appear here with cooldown audit status.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun SignalLogCard(entry: SignalLogEntry) {
  val trading = LocalTradingColors.current
  val signalColor =
    when (entry.signal) {
      SignalAction.CALL -> trading.callColor
      SignalAction.PUT -> trading.putColor
      SignalAction.WAIT -> trading.waitColor
    }
  val timeText = remember(entry.timestampMs) {
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(entry.timestampMs))
  }

  Surface(
    modifier = Modifier.fillMaxWidth().testTag("signal_log_item_${entry.id}"),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, trading.cardBorder),
    tonalElevation = 1.dp,
  ) {
    Column(modifier = Modifier.padding(12.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          PillBadge(
            text = "${entry.signal.label} ${entry.confidencePercent}%",
            color = signalColor,
            background = signalColor.copy(alpha = 0.16f),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = entry.pairName,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
        }

        Text(
          text = "$timeText • ${formatPrice(entry.price)}",
          fontFamily = JetBrainsMonoFontFamily,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Spacer(Modifier.height(6.dp))
      Text(
        text = entry.summary,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      Spacer(Modifier.height(8.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector =
            if (entry.notificationSent) Icons.Default.NotificationsActive
            else Icons.Default.NotificationsOff,
          contentDescription = "Notification dispatch status",
          tint =
            if (entry.notificationSent) trading.callColor
            else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text =
            when {
              entry.notificationSent -> "Alert notification dispatched"
              entry.suppressedByCooldown -> "Muted by anti-spam cooldown"
              else -> "WAIT / no alert triggered"
            },
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
          color =
            when {
              entry.notificationSent -> trading.callColor
              entry.suppressedByCooldown -> trading.waitColor
              else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
      }
    }
  }
}
