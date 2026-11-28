package com.example.quotexm1analyzer

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.app.NotificationCompat

class ScreenAnalyzerService : Service() {

    companion object {
        const val ACTION_START = "com.example.quotexm1analyzer.action.START_SCAN"
        const val ACTION_STOP = "com.example.quotexm1analyzer.action.STOP_SCAN"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "quotex_m1_scan_channel"
        private const val NOTIFICATION_ID = 1001
        private const val SCAN_INTERVAL_MS = 1000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjectionManager: MediaProjectionManager? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var tvStatus: TextView? = null
    private var tvFrames: TextView? = null
    private var tvSignal: TextView? = null

    @Volatile
    private var isScanning = false
    private var frameCount = 0
    private var lastProcessTimeMs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                stopScanningInternal()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopScanningInternal()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent?.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                startForegroundServiceSafely()

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startScreenCaptureAndHud(resultCode, resultData)
                } else {
                    showHudOverlay()
                    updateHudText("SCAN READY", "0 frames", "WAITING FOR PROJECTION")
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundServiceSafely() {
        val notification = buildNotification("Quotex M1 Live Scan active")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startScreenCaptureAndHud(resultCode: Int, resultData: Intent) {
        stopCaptureResources()

        val projection = mediaProjectionManager?.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            updateHudText("PROJECTION FAILED", "$frameCount frames", "RETRY SCAN")
            return
        }

        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(metrics)

        val width = (metrics.widthPixels / 2).coerceAtLeast(360)
        val height = (metrics.heightPixels / 2).coerceAtLeast(640)
        val density = metrics.densityDpi

        val thread = HandlerThread("QuotexFrameCaptureThread").apply { start() }
        val handler = Handler(thread.Looper)
        captureThread = thread
        captureHandler = handler

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "QuotexM1VirtualDisplay",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        isScanning = true
        frameCount = 0
        lastProcessTimeMs = 0L

        // Show HUD immediately without waiting for app usage stats
        showHudOverlay()
        updateHudText("LIVE SCANNING", "0 frames", "ANALYZING CHART...")

        reader.setOnImageAvailableListener({ imgReader ->
            val now = System.currentTimeMillis()
            if (!isScanning || now - lastProcessTimeMs < SCAN_INTERVAL_MS) {
                imgReader.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }

            val image = imgReader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                lastProcessTimeMs = now
                val bitmap = imageToBitmap(image, width, height)
                processCapturedFrame(bitmap)
                bitmap?.recycle()
            } finally {
                image.close()
            }
        }, handler)
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width

        val rawBitmap = Bitmap.createBitmap(
            width + rowPadding / pixelStride,
            height,
            Bitmap.Config.ARGB_8888
        )
        rawBitmap.copyPixelsFromBuffer(buffer)

        return if (rowPadding == 0) {
            rawBitmap
        } else {
            val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
            rawBitmap.recycle()
            cropped
        }
    }

    private fun processCapturedFrame(bitmap: Bitmap?) {
        if (bitmap == null) return
        frameCount += 1
        val currentFrames = frameCount

        // Hook your real chart / EMA / Bollinger / volume analyzer here
        mainHandler.post {
            if (isScanning) {
                updateHudText(
                    status = "LIVE SCANNING",
                    frames = "$currentFrames frames",
                    signal = "WATCHING M1 CHART"
                )
            }
        }
    }

    private fun showHudOverlay() {
        if (!Settings.canDrawOverlays(this)) return
        if (hudView != null) {
            hudView?.visibility = View.VISIBLE
            return
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 180
        }

        val container = try {
            LayoutInflater.from(this).inflate(R.layout.overlay_hud, null)
        } catch (_: Exception) {
            createFallbackHudView()
        }

        tvStatus = container.findViewById(R.id.tvHudStatus)
        tvFrames = container.findViewById(R.id.tvHudFrames)
        tvSignal = container.findViewById(R.id.tvHudSignal)
        container.findViewById<View>(R.id.btnHudClose)?.setOnClickListener {
            stopScanningInternal()
        }

        // Allow dragging the HUD around the screen
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    try {
                        windowManager?.updateViewLayout(container, params)
                    } catch (_: Exception) {
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager?.addView(container, params)
            hudView = container
        } catch (_: Exception) {
            hudView = null
        }
    }

    private fun createFallbackHudView(): View {
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(24, 18, 24, 18)
            setBackgroundColor(0xD9101820.toInt())
        }

        val statusView = TextView(this).apply {
            id = R.id.tvHudStatus
            setTextColor(0xFF00E676.toInt())
            textSize = 12f
            text = "LIVE SCANNING"
        }

        val framesView = TextView(this).apply {
            id = R.id.tvHudFrames
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 12f
            text = "0 frames"
        }

        val signalView = TextView(this).apply {
            id = R.id.tvHudSignal
            setTextColor(0xFFFFD54F.toInt())
            textSize = 12f
            text = "WATCHING M1 CHART"
        }

        val closeBtn = ImageButton(this).apply {
            id = R.id.btnHudClose
            contentDescription = "Stop scan"
            setBackgroundColor(0x00000000)
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
        }

        root.addView(statusView)
        root.addView(framesView)
        root.addView(signalView)
        root.addView(closeBtn)
        return root
    }

    private fun updateHudText(status: String, frames: String, signal: String) {
        tvStatus?.text = status
        tvFrames?.text = frames
        tvSignal?.text = signal
    }

    private fun removeHudOverlay() {
        hudView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        hudView = null
        tvStatus = null
        tvFrames = null
        tvSignal = null
    }

    private fun stopCaptureResources() {
        isScanning = false
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }

    private fun stopScanningInternal() {
        stopCaptureResources()
        removeHudOverlay()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopCaptureResources()
        removeHudOverlay()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Quotex M1 Screen Scan",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("QuotexM1Analyzer")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }
}
