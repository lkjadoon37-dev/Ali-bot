
package com.example.service

import android.app.Activity
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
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
import android.widget.LinearLayout
import android.widget.TextView
import com.example.data.AnalyzerStateHolder
import com.example.vision.FrameAnalysisPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class ScreenAnalyzerService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_SCAN"
        const val ACTION_STOP = "com.example.action.STOP_SCAN"
        const val ACTION_START_SCAN = "com.example.action.START_SCAN"
        const val ACTION_STOP_SCAN = "com.example.action.STOP_SCAN"
        const val ACTION_TOGGLE_HUD = "com.example.action.TOGGLE_HUD"
        const val ACTION_HIDE_HUD = "com.example.action.HIDE_HUD"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val NOTIFICATION_ID = 1001
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val analysisScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var pipeline: FrameAnalysisPipeline
    private lateinit var signalNotificationManager: SignalNotificationManager

    private val analysisInProgress = AtomicBoolean(false)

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
    private var tvSmc: TextView? = null
    private var tvReversal: TextView? = null
    private var tvTrend: TextView? = null
    private var tvCandle: TextView? = null

    private var foregroundMonitorStarted = false

    @Volatile
    private var isTargetAppForeground = true

    @Volatile
    private var hudManuallyHidden = false

    private val usageStatsManager by lazy {
        getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    }

    @Volatile
    private var isScanning = false

    private var frameCount = 0

    @Volatile
    private var captureCallbackCount = 0

    private var lastProcessTimeMs = 0L

    private val foregroundAppMonitor = object : Runnable {
        override fun run() {
            if (!isScanning) {
                stopForegroundAppMonitor()
                return
            }

            val foregroundPackage = getForegroundPackage()

            if (!foregroundPackage.isNullOrBlank()) {
                val targetIsForeground = isQuotexTarget(foregroundPackage)
                isTargetAppForeground = targetIsForeground
                if (targetIsForeground) {
                    if (!hudManuallyHidden &&
                        (hudView == null || hudView?.visibility != View.VISIBLE)
                    ) {
                        showHudOverlay()
                    }
                } else {
                    // Keep the foreground service and MediaProjection alive;
                    // hide the HUD and ignore frames until Quotex returns.
                    hudView?.visibility = View.GONE
                }
            }

            mainHandler.postDelayed(this, 900L)
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            mainHandler.post {
                stopScanningInternal()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        mediaProjectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager

        windowManager =
            getSystemService(Context.WINDOW_SERVICE) as WindowManager

        signalNotificationManager = SignalNotificationManager(this)
        pipeline = FrameAnalysisPipeline(
            candleHistoryStore = com.example.data.CandleHistoryStore(this)
        )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_STOP, ACTION_STOP_SCAN -> {
                stopScanningInternal()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_HUD -> {
                if (hudView?.visibility == View.VISIBLE) {
                    hudManuallyHidden = true
                    hudView?.visibility = View.GONE
                } else {
                    hudManuallyHidden = false
                    showHudOverlay()
                }
                return if (isScanning) START_STICKY else START_NOT_STICKY
            }

            ACTION_HIDE_HUD -> {
                hudManuallyHidden = true
                hudView?.visibility = View.GONE
                return if (isScanning) START_STICKY else START_NOT_STICKY
            }

            ACTION_START, ACTION_START_SCAN, null -> {

                val resultCode = intent?.getIntExtra(
                    EXTRA_RESULT_CODE,
                    Activity.RESULT_CANCELED
                ) ?: Activity.RESULT_CANCELED

                val resultData: Intent? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent?.getParcelableExtra(
                            EXTRA_RESULT_DATA,
                            Intent::class.java
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        intent?.getParcelableExtra(EXTRA_RESULT_DATA)
                    }

                startForegroundServiceSafely()

                if (resultCode == Activity.RESULT_OK && resultData != null) {
                    startScreenCaptureAndHud(resultCode, resultData)
                } else {
                    showHudOverlay()
                    updateHudText(
                        "SCAN READY",
                        "0 frames",
                        "WAITING FOR PROJECTION"
                    )
                    stopSelf()
                }
            }
        }

        // Keep the foreground scanner alive while the user switches apps.
        // Android may still revoke screen-capture permission independently.
        return if (isScanning) START_STICKY else START_NOT_STICKY
    }

    private fun startForegroundServiceSafely() {
        val notification =
            signalNotificationManager.buildForegroundNotification(
                "Quotex M1 Live Scan active"
            )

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

    private fun startForegroundAppMonitor() {
        if (foregroundMonitorStarted) return

        foregroundMonitorStarted = true
        mainHandler.removeCallbacks(foregroundAppMonitor)
        mainHandler.post(foregroundAppMonitor)
    }

    private fun stopForegroundAppMonitor() {
        foregroundMonitorStarted = false
        mainHandler.removeCallbacks(foregroundAppMonitor)
    }

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE)
                as AppOpsManager

            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    packageName
                )
            }

            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun getForegroundPackage(): String? {
        if (!hasUsageAccess()) return null

        return try {
            val now = System.currentTimeMillis()
            val events = usageStatsManager.queryEvents(
                now - 24L * 60L * 60L * 1000L,
                now
            )

            val event = UsageEvents.Event()
            var currentPackage: String? = null

            while (events.hasNextEvent()) {
                events.getNextEvent(event)

                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        currentPackage = event.packageName
                    }

                    UsageEvents.Event.ACTIVITY_PAUSED -> {
                        if (currentPackage == event.packageName) {
                            currentPackage = null
                        }
                    }

                    else -> {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                            @Suppress("DEPRECATION")
                            when (event.eventType) {
                                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                                    currentPackage = event.packageName
                                }

                                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                                    if (currentPackage == event.packageName) {
                                        currentPackage = null
                                    }
                                }
                            }
                        }
                    }
                }
            }

            currentPackage
        } catch (_: Exception) {
            null
        }
    }

    private fun isQuotexTarget(targetPackage: String): Boolean {
        if (targetPackage == packageName) return false

        if (targetPackage == "com.android.chrome") return true

        if (targetPackage.contains("quotex", ignoreCase = true)) {
            return true
        }

        return try {
            val appInfo = packageManager.getApplicationInfo(
                targetPackage,
                0
            )

            val appLabel = packageManager
                .getApplicationLabel(appInfo)
                .toString()

            appLabel.contains("quotex", ignoreCase = true) &&
                !appLabel.contains("analyzer", ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun startScreenCaptureAndHud(
        resultCode: Int,
        resultData: Intent
    ) {
        hudManuallyHidden = false
        stopCaptureResources()

        val projection =
            mediaProjectionManager?.getMediaProjection(resultCode, resultData)

        if (projection == null) {
            showHudOverlay()
            updateHudText(
                "PROJECTION FAILED",
                "0 frames",
                "RETRY SCAN"
            )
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

        val thread = HandlerThread(
            "QuotexFrameCaptureThread"
        ).apply {
            start()
        }

        val handler = Handler(thread.looper)

        captureThread = thread
        captureHandler = handler

        val reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        )

        imageReader = reader

        isScanning = true
        frameCount = 0
        captureCallbackCount = 0
        lastProcessTimeMs = 0L

        AnalyzerStateHolder.updateScanStatus {
            it.copy(
                isScanning = true,
                statusMessage = "Waiting for screen frame"
            )
        }

        startForegroundAppMonitor()

        reader.setOnImageAvailableListener(
            { imgReader ->
                captureCallbackCount++

                handleAvailableImage(
                    imgReader,
                    width,
                    height
                )
            },
            handler
        )

        try {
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
        } catch (error: Exception) {
            updateErrorStatus(
                "Virtual display failed: ${error.message ?: "unknown error"}"
            )
            stopCaptureResources()
            return
        }

        if (virtualDisplay == null) {
            updateHudText(
                "VIRTUAL DISPLAY FAILED",
                "0 callbacks • 0 frames",
                "STOP AND RETRY SCAN"
            )
            stopCaptureResources()
            return
        }

        AnalyzerStateHolder.updateScanStatus {
            it.copy(
                isScanning = true,
                statusMessage = "Live screen capture active"
            )
        }
    }

    private fun handleAvailableImage(
        imgReader: ImageReader,
        width: Int,
        height: Int
    ) {
        if (!isScanning) {
            imgReader.acquireLatestImage()?.close()
            return
        }

        if (!isTargetAppForeground) {
            imgReader.acquireLatestImage()?.close()
            return
        }

        val now = System.currentTimeMillis()

        val scanInterval = AnalyzerStateHolder.settings.value
            .scanIntervalMs
            .coerceIn(600L, 4000L)

        if (now - lastProcessTimeMs < scanInterval) {
            imgReader.acquireLatestImage()?.close()
            return
        }

        if (!analysisInProgress.compareAndSet(false, true)) {
            imgReader.acquireLatestImage()?.close()
            return
        }

        val image = try {
            imgReader.acquireLatestImage()
        } catch (error: Exception) {
            analysisInProgress.set(false)
            updateErrorStatus(
                "Image acquire failed: ${error.message ?: "unknown error"}"
            )
            return
        }

        if (image == null) {
            analysisInProgress.set(false)
            return
        }

        val bitmap = try {
            imageToBitmap(image, width, height)
        } catch (error: Exception) {
            updateErrorStatus(
                "Frame capture failed: ${error.message ?: "unknown error"}"
            )
            null
        } finally {
            image.close()
        }

        if (bitmap == null) {
            analysisInProgress.set(false)
            return
        }

        lastProcessTimeMs = now

        analysisScope.launch {
            try {
                val result = pipeline.analyzeLiveBitmap(bitmap)

                if (!isScanning) return@launch

                val safeResult = result.copy(previewBitmap = null)

                val dispatch =
                    signalNotificationManager.maybeNotifySignal(
                        safeResult,
                        AnalyzerStateHolder.settings.value
                    )

                AnalyzerStateHolder.recordResult(
                    result = safeResult,
                    notificationSent = dispatch.notificationSent,
                    suppressedByCooldown = dispatch.suppressedByCooldown,
                    incrementFrameCount = true
                )

                frameCount++

                val pairText = safeResult.pairName.ifBlank {
                    "UNKNOWN PAIR"
                }

                val priceText =
                    if (safeResult.currentPrice.isFinite()) {
                        String.format(
                            java.util.Locale.US,
                            "%.6f",
                            safeResult.currentPrice
                        )
                    } else {
                        "--"
                    }

                val signalText =
                    "INDICATOR: ${safeResult.signal.label} • ${safeResult.confidencePercent}%"
                val smcText =
                    "SMC: ${safeResult.smcSignal.label} • ${safeResult.smcConfidencePercent}%"
                val reversalText =
                    "REVERSAL: ${safeResult.reversalSignal.label} • ${safeResult.reversalPhase} • ${safeResult.reversalConfidencePercent}%"

                val trendText = "TREND: ${safeResult.trend.name}"
                val lastCandle = safeResult.candles.lastOrNull()

                val candleText = if (lastCandle != null) {
                    val direction =
                        if (lastCandle.isBullish) "BULLISH" else "BEARISH"

                    val open = String.format(
                        java.util.Locale.US,
                        "%.6f",
                        lastCandle.open
                    )

                    val close = String.format(
                        java.util.Locale.US,
                        "%.6f",
                        lastCandle.close
                    )

                    val comparison = when (safeResult.signal) {
                        com.example.model.SignalAction.CALL ->
                            if (lastCandle.isBullish) "MATCH" else "MISMATCH"

                        com.example.model.SignalAction.PUT ->
                            if (!lastCandle.isBullish) "MATCH" else "MISMATCH"

                        else -> "WAIT"
                    }

                    "LAST CANDLE: $direction | O: $open | C: $close | $comparison"
                } else {
                    "LAST CANDLE: NO DATA"
                }

                val statusText =
                    "$pairText • ${safeResult.mode.label}"

                val framesText =
                    "$frameCount frames • Price: $priceText"

                mainHandler.post {
                    if (isScanning) {
                        updateHudText(
                            pairText,
                            framesText,
                            signalText,
                            trendText,
                            candleText,
                            smcText,
                            reversalText
                        )

                        updateForegroundNotification(statusText)
                    }
                }

            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateErrorStatus(
                    "Analysis failed: ${error.message ?: "unknown error"}"
                )
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }

                analysisInProgress.set(false)
            }
        }
    }

    private fun updateErrorStatus(message: String) {
        AnalyzerStateHolder.updateScanStatus {
            it.copy(statusMessage = message)
        }

        mainHandler.post {
            if (isScanning) {
                updateHudText(
                    "LIVE SCANNING",
                    "$captureCallbackCount callbacks • $frameCount frames",
                    "WAIT / $message"
                )
            }
        }
    }

    private fun updateForegroundNotification(summary: String) {
        try {
            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager

            manager.notify(
                NOTIFICATION_ID,
                signalNotificationManager.buildForegroundNotification(summary)
            )
        } catch (_: Exception) {
        }
    }

    private fun imageToBitmap(
        image: Image,
        width: Int,
        height: Int
    ): Bitmap? {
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
            val cropped = Bitmap.createBitmap(
                rawBitmap,
                0,
                0,
                width,
                height
            )

            rawBitmap.recycle()
            cropped
        }
    }

    private fun showHudOverlay() {
        if (!Settings.canDrawOverlays(this)) return

        if (hudView != null) {
            hudView?.visibility = View.VISIBLE
            return
        }

        val layoutType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
            x = 16
            y = 150
        }

        val container = inflateHudSafely()
        bindHudViews(container)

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
                    params.x =
                        initialX + (event.rawX - initialTouchX).toInt()

                    params.y =
                        initialY + (event.rawY - initialTouchY).toInt()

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

    private fun inflateHudSafely(): View {
        val layoutResId = resources.getIdentifier(
            "overlay_hud",
            "layout",
            packageName
        )

        if (layoutResId != 0) {
            try {
                return LayoutInflater.from(this).inflate(
                    layoutResId,
                    null
                )
            } catch (_: Exception) {
            }
        }

        return createFallbackHudView()
    }

    private fun bindHudViews(container: View) {
        val statusId = resources.getIdentifier(
            "tvHudStatus",
            "id",
            packageName
        )

        val framesId = resources.getIdentifier(
            "tvHudFrames",
            "id",
            packageName
        )

        val signalId = resources.getIdentifier(
            "tvHudSignal",
            "id",
            packageName
        )

        val closeId = resources.getIdentifier(
            "btnHudClose",
            "id",
            packageName
        )

        tvStatus =
            if (statusId != 0) {
                container.findViewById(statusId)
            } else {
                container.findViewWithTag("tvHudStatus")
            }

        tvFrames =
            if (framesId != 0) {
                container.findViewById(framesId)
            } else {
                container.findViewWithTag("tvHudFrames")
            }

        tvSignal =
            if (signalId != 0) {
                container.findViewById(signalId)
            } else {
                container.findViewWithTag("tvHudSignal")
            }

        tvSmc = container.findViewWithTag("tvHudSmc")
        tvReversal = container.findViewWithTag("tvHudReversal")
        tvTrend = container.findViewWithTag("tvHudTrend")
        tvCandle = container.findViewWithTag("tvHudCandle")

        val closeView: View? =
            if (closeId != 0) {
                container.findViewById(closeId)
            } else {
                container.findViewWithTag("btnHudClose")
            }

        closeView?.contentDescription = "Hide HUD"
        closeView?.setOnClickListener {
            hudManuallyHidden = true
            hudView?.visibility = View.GONE
            AnalyzerStateHolder.updateScanStatus {
                it.copy(isHudVisible = false)
            }
        }
    }

    private fun createFallbackHudView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 24)
            setBackgroundColor(0xE61A2633.toInt())
            minimumWidth =
                (resources.displayMetrics.widthPixels * 0.62f).toInt()
            elevation = 12f
        }

        val statusView = TextView(this).apply {
            tag = "tvHudStatus"
            setTextColor(0xFF40E0D0.toInt())
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            text = "WAITING FOR PAIR"
            setPadding(0, 0, 0, 10)
        }

        val framesView = TextView(this).apply {
            tag = "tvHudFrames"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            text = "0 frames • Price: --"
            setPadding(0, 0, 0, 10)
        }

        val signalView = TextView(this).apply {
            tag = "tvHudSignal"
            setTextColor(0xFFFFD54F.toInt())
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            text = "ANALYZING..."
        }

        val smcView = TextView(this).apply {
            tag = "tvHudSmc"
            setTextColor(0xFF00E676.toInt())
            textSize = 17f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            text = "SMC: WAIT • 0%"
            setPadding(0, 0, 0, 8)
        }

        val reversalView = TextView(this).apply {
            tag = "tvHudReversal"
            setTextColor(0xFFFFD54F.toInt())
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            text = "REVERSAL: WAIT • NO SETUP • 0%"
            setPadding(0, 0, 0, 8)
        }

        val trendView = TextView(this).apply {
            tag = "tvHudTrend"
            setTextColor(0xFF80CBC4.toInt())
            textSize = 15f
            text = "TREND: --"
            setPadding(0, 0, 0, 8)
        }

        val candleView = TextView(this).apply {
            tag = "tvHudCandle"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            text = "LAST CANDLE: --"
            setPadding(0, 0, 0, 8)
        }

        val closeBtn = ImageButton(this).apply {
            tag = "btnHudClose"
            contentDescription = "Hide HUD"
            setBackgroundColor(0x00000000)
            setImageResource(
                android.R.drawable.ic_menu_close_clear_cancel
            )
        }

        root.addView(statusView)
        root.addView(framesView)
        root.addView(signalView)
        root.addView(smcView)
        root.addView(reversalView)
        root.addView(trendView)
        root.addView(candleView)
        root.addView(closeBtn)

        return root
    }

    private fun updateHudText(
        status: String,
        frames: String,
        signal: String,
        trend: String = "TREND: --",
        candle: String = "LAST CANDLE: --",
        smc: String = "SMC: WAIT • 0%",
        reversal: String = "REVERSAL: WAIT • NO SETUP • 0%"
    ) {
        tvStatus?.text = status
        tvFrames?.text = frames
        tvSignal?.text = signal
        tvSmc?.text = smc
        tvReversal?.text = reversal
        tvReversal?.setTextColor(
            when {
                reversal.contains("CALL", ignoreCase = true) -> 0xFF00E676.toInt()
                reversal.contains("PUT", ignoreCase = true) -> 0xFFFF3D57.toInt()
                else -> 0xFFFFD54F.toInt()
            }
        )
        tvSmc?.setTextColor(
            when {
                smc.contains("CALL", ignoreCase = true) -> 0xFF00E676.toInt()
                smc.contains("PUT", ignoreCase = true) -> 0xFFFF3D57.toInt()
                else -> 0xFFFFD54F.toInt()
            }
        )
        tvTrend?.text = trend
        tvCandle?.text = candle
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
        tvSmc = null
        tvReversal = null
        tvTrend = null
        tvCandle = null
    }

    private fun stopCaptureResources() {
        isScanning = false
        stopForegroundAppMonitor()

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

        AnalyzerStateHolder.updateScanStatus {
            it.copy(
                isScanning = false,
                isHudVisible = false,
                statusMessage = "Live screen scan stopped"
            )
        }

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
        analysisScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
