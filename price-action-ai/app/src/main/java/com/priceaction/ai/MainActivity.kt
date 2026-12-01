package com.priceaction.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.priceaction.ai.capture.ScreenCaptureService

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var signal: TextView
    private lateinit var details: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val service = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra("resultCode", result.resultCode); putExtra("resultData", result.data)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            status.text = "Screen capture permission granted. Keep Quotex chart visible."
        } else status.text = "Screen capture permission was not granted."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 36, 28, 24) }
        root.addView(TextView(this).apply { text = "PRICE ACTION AI"; textSize = 25f })
        root.addView(TextView(this).apply { text = "M1 • Candle Reaction • Round Numbers • One-Sided Momentum"; textSize = 13f })
        status = TextView(this).apply { text = "Screen scanner not connected"; textSize = 16f; setPadding(0, 28, 0, 18) }
        root.addView(status)
        root.addView(Button(this).apply { text = "START SCREEN SCAN"; setOnClickListener {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            captureLauncher.launch(manager.createScreenCaptureIntent())
        } })
        root.addView(Button(this).apply { text = "STOP SCAN"; setOnClickListener { stopService(Intent(this@MainActivity, ScreenCaptureService::class.java)); status.text = "Scanner stopped" } })
        signal = TextView(this).apply { text = "WAIT"; textSize = 38f; setPadding(0, 28, 0, 8) }
        root.addView(signal)
        details = TextView(this).apply { textSize = 15f; text = "No candle data yet." }
        root.addView(details)
        root.addView(TextView(this).apply {
            text = "\nAnalysis uses visible chart pixels and relative candle shape. Real traded volume is not available from screen pixels. Round-number decisions require calibrated real prices; this first build does not invent price values."
            textSize = 12f
        })
        setContentView(ScrollView(this).apply { addView(root) })
        handler.post(poll)
    }

    private val poll = object : Runnable {
        override fun run() {
            val p = getSharedPreferences("price_action", MODE_PRIVATE)
            if (p.getBoolean("screenConnected", false)) {
                val dir = p.getString("direction", "WAIT") ?: "WAIT"
                signal.text = dir + if (dir == "WAIT") "" else "  " + p.getInt("confidence", 0) + "%"
                status.text = "Screen scanner connected • last frame minute " + p.getLong("lastFrameMinute", 0L)
                details.text = "Candle: " + p.getString("candleType", "UNKNOWN") +
                    "\nEstimated buying pressure: " + p.getInt("buy", 0) + "%" +
                    "\nEstimated selling pressure: " + p.getInt("sell", 0) + "%" +
                    "\nReasons: " + p.getString("reasons", "—")
            }
            handler.postDelayed(this, 500L)
        }
    }
    override fun onDestroy() { handler.removeCallbacks(poll); super.onDestroy() }
}
