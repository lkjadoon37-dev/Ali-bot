package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class ScreenAnalyzerService : Service() {

  override fun onCreate() {
    super.onCreate()
    createChannel()
    startForeground(NOTIFICATION_ID, buildNotification())
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP_SCAN -> {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
      }
      ACTION_START_SCAN, ACTION_TOGGLE_HUD -> {
        startForeground(NOTIFICATION_ID, buildNotification())
      }
    }
    return START_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun createChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          CHANNEL_ID,
          "Screen Analyzer Service",
          NotificationManager.IMPORTANCE_LOW,
        )
      val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      manager.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(): Notification {
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("Quotex Analyzer Running")
      .setContentText("Monitoring chart screen")
      .setSmallIcon(android.R.drawable.ic_menu_view)
      .build()
  }

  companion object {
    const val CHANNEL_ID = "screen_analyzer_channel"
    const val NOTIFICATION_ID = 1001
    const val ACTION_START_SCAN = "com.example.service.ACTION_START_SCAN"
    const val ACTION_STOP_SCAN = "com.example.service.ACTION_STOP_SCAN"
    const val ACTION_TOGGLE_HUD = "com.example.service.ACTION_TOGGLE_HUD"
    const val EXTRA_RESULT_CODE = "com.example.service.EXTRA_RESULT_CODE"
    const val EXTRA_RESULT_DATA = "com.example.service.EXTRA_RESULT_DATA"
  }
}
