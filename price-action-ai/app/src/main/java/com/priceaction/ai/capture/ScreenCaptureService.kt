package com.priceaction.ai.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import com.priceaction.ai.analysis.PriceActionEngine

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var lastMinute: Long = -1L
    private val sampler = ScreenCandleSampler()
    private val engine = PriceActionEngine()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(71, notification("Screen analysis is active"))
        val code = intent?.getIntExtra("resultCode", 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("resultData", Intent::class.java)
                   else @Suppress("DEPRECATION") intent?.getParcelableExtra("resultData")
        if (code == 0 || data == null) { stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = manager.getMediaProjection(code, data)
        startCapture()
        return START_STICKY
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        thread = HandlerThread("price-action-capture").also { it.start() }
        val handler = Handler(thread!!.looper)
        reader = ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopCapture(); stopSelf() }
        }, handler)
        display = projection?.createVirtualDisplay(
            "PriceActionAI", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler
        )
        reader?.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val bitmap = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
                bitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
                val candles = sampler.sample(cropped)
                if (candles.size >= 2) {
                    val nowMinute = System.currentTimeMillis() / 60_000L
                    val previous = candles.dropLast(1)
                    val current = candles.last()
                    val signal = engine.analyze(current, previous)
                    val prefs = getSharedPreferences("price_action", MODE_PRIVATE)
                    prefs.edit().putString("direction", signal.direction.name)
                        .putInt("confidence", signal.confidence)
                        .putString("reasons", signal.reasons.joinToString(" • "))
                        .putString("candleType", signal.candleType)
                        .putInt("buy", signal.buyingPressure).putInt("sell", signal.sellingPressure)
                        .putLong("lastFrameMinute", nowMinute).putBoolean("screenConnected", true).apply()
                }
                bitmap.recycle()
                cropped.recycle()
            } catch (_: Throwable) {
                getSharedPreferences("price_action", MODE_PRIVATE).edit().putBoolean("screenConnected", false).apply()
            } finally { image.close() }
        }, handler)
    }

    private fun stopCapture() {
        reader?.setOnImageAvailableListener(null, null)
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.stop(); projection = null
        thread?.quitSafely(); thread = null
    }

    override fun onDestroy() { stopCapture(); super.onDestroy() }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("pa_capture", "Price Action screen capture", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }
    private fun notification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "pa_capture") else Notification.Builder(this)
        return builder.setContentTitle("Price Action AI").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
    }
}
