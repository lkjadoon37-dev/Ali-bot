package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.AnalyzerSettings
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import java.util.concurrent.ConcurrentHashMap

data class NotificationDispatchResult(
  val notificationSent: Boolean,
  val suppressedByCooldown: Boolean,
)

class SignalNotificationManager(private val context: Context) {

  companion object {
    const val CHANNEL_SCAN_SERVICE = "scan_service_channel"
    const val CHANNEL_TRADE_ALERTS = "trade_signal_channel"
    const val SERVICE_NOTIFICATION_ID = 1001
    private const val SIGNAL_NOTIFICATION_BASE_ID = 2000

    // Strictly limit to 1 notification per 1-minute candle window
    private const val CANDLE_WINDOW_MS = 60_000L
    private const val MAX_ALERTS_PER_CANDLE = 1
  }

  private val notificationManager =
    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

  private val lastKeyAlertTime = ConcurrentHashMap<String, Long>()
  private val candleAlertCounts = ConcurrentHashMap<Long, Int>()
  @Volatile private var lastGlobalAlertTimeMs: Long = 0L

  init {
    ensureChannels()
  }

  fun ensureChannels() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val scanChannel =
        NotificationChannel(
          CHANNEL_SCAN_SERVICE,
          context.getString(R.string.channel_scan_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = context.getString(R.string.channel_scan_desc)
          setShowBadge(false)
        }

      val alertChannel =
        NotificationChannel(
          CHANNEL_TRADE_ALERTS,
          context.getString(R.string.channel_alerts_name),
          NotificationManager.IMPORTANCE_HIGH,
        ).apply {
          description = context.getString(R.string.channel_alerts_desc)
          enableVibration(true)
        }

      notificationManager.createNotificationChannel(scanChannel)
      notificationManager.createNotificationChannel(alertChannel)
    }
  }

  fun buildForegroundNotification(statusSummary: String? = null): Notification {
    val openAppIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val openPending =
      PendingIntent.getActivity(
        context,
        0,
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val stopIntent =
      Intent(context, ScreenAnalyzerService::class.java).apply {
        action = ScreenAnalyzerService.ACTION_STOP_SCAN
      }
    val stopPending =
      PendingIntent.getService(
        context,
        1,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val toggleHudIntent =
      Intent(context, ScreenAnalyzerService::class.java).apply {
        action = ScreenAnalyzerService.ACTION_TOGGLE_HUD
      }
    val toggleHudPending =
      PendingIntent.getService(
        context,
        2,
        toggleHudIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    return NotificationCompat.Builder(context, CHANNEL_SCAN_SERVICE)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle(context.getString(R.string.notif_scanning_title))
      .setContentText(statusSummary ?: context.getString(R.string.notif_scanning_text))
      .setContentIntent(openPending)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .addAction(0, context.getString(R.string.action_toggle_hud), toggleHudPending)
      .addAction(0, context.getString(R.string.action_stop_scan), stopPending)
      .build()
  }

  @Synchronized
  fun maybeNotifySignal(
    result: SignalAnalysisResult,
    settings: AnalyzerSettings,
    nowMs: Long = System.currentTimeMillis(),
  ): NotificationDispatchResult {
    // Switch OFF or permission missing -> no notification
    if (!settings.notificationsEnabled || !hasNotificationPermission()) {
      return NotificationDispatchResult(notificationSent = false, suppressedByCooldown = false)
    }

    val effectiveThreshold = minOf(result.thresholdPercent, 65)
    val isActionableSignal =
      result.signal != SignalAction.WAIT && result.confidencePercent >= effectiveThreshold

    if (!isActionableSignal) {
      return NotificationDispatchResult(notificationSent = false, suppressedByCooldown = false)
    }

    // Cleanup old candle buckets
    val currentCandleBucket = nowMs / CANDLE_WINDOW_MS
    candleAlertCounts.keys.removeIf { it < currentCandleBucket - 2 }

    val alertsInCurrentCandle = candleAlertCounts[currentCandleBucket] ?: 0
    if (alertsInCurrentCandle >= MAX_ALERTS_PER_CANDLE) {
      return NotificationDispatchResult(notificationSent = false, suppressedByCooldown = true)
    }

    val cooldownMs = (settings.alertCooldownSeconds * 1000L).coerceAtLeast(CANDLE_WINDOW_MS)
    val signalKey = "${result.pairName}_${result.signal.name}"
    val lastKeyTime = lastKeyAlertTime[signalKey] ?: 0L

    val keyInCooldown = (nowMs - lastKeyTime) < cooldownMs
    val globalInCooldown = (nowMs - lastGlobalAlertTimeMs) < CANDLE_WINDOW_MS
    if (keyInCooldown || globalInCooldown) {
      return NotificationDispatchResult(notificationSent = false, suppressedByCooldown = true)
    }

    lastKeyAlertTime[signalKey] = nowMs
    lastGlobalAlertTimeMs = nowMs
    candleAlertCounts[currentCandleBucket] = alertsInCurrentCandle + 1

    val openIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
    val openPending =
      PendingIntent.getActivity(
        context,
        10,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val decimals = if (result.currentPrice > 50.0) 3 else 5
    val priceFormatted = String.format("%.${decimals}f", result.currentPrice)
    val supText =
      result.srSummary.immediateSupport?.let { String.format("%.${decimals}f", it.price) } ?: "—"
    val resText =
      result.srSummary.immediateResistance?.let { String.format("%.${decimals}f", it.price) } ?: "—"

    val title = "${result.signal.label} • ${result.pairName} (${result.confidencePercent}%)"
    val body =
      "Price $priceFormatted | ${result.trend.label} | S: $supText • R: $resText | ${result.pattern.displayName}"

    val notification =
      NotificationCompat.Builder(context, CHANNEL_TRADE_ALERTS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n${result.decisionSummary}"))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(openPending)
        .build()

    val notifId = SIGNAL_NOTIFICATION_BASE_ID + (signalKey.hashCode() and 0x7FFF) % 500
    notificationManager.notify(notifId, notification)

    return NotificationDispatchResult(notificationSent = true, suppressedByCooldown = false)
  }

  private fun hasNotificationPermission(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }
}
