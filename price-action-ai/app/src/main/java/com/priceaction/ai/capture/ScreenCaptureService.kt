package com.priceaction.ai.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.Gravity
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.priceaction.ai.analysis.PriceActionEngine
import com.priceaction.ai.analysis.PriceLevelAnalyzer
import com.priceaction.ai.analysis.PriceScaleCalibration
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.AxisPricePoint

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val fastPriceMonitor = FastPriceMonitor()
    @Volatile private var activeLevels = PriceLevelSnapshot()
    @Volatile private var fullAnalysisRequested = true
    private var lastFastMonitorMs = 0L
    private var lastScheduledFullScanMs = 0L
    private var hudView: TextView? = null
    private var levelOverlay: SupportResistanceOverlayView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sampler = ScreenCandleSampler()
    private val engine = PriceActionEngine()
    // Reused across completed M1 candles so the overlay can apply zone hysteresis.
    private val levelAnalyzer = PriceLevelAnalyzer()
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastOcrAttemptMs = 0L
    @Volatile private var ocrInProgress = false
    @Volatile private var activeCalibration: PriceScaleCalibration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSharedPreferences("price_action", MODE_PRIVATE).edit()
            .putBoolean("screenConnected", false).apply()
        createChannel()
        startForeground(71, notification("Screen analysis is active"))
        createHud()
        createLevelOverlay()
        val code = intent?.getIntExtra("resultCode", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra("resultData", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("resultData")
        }
        if (code == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager)
            .getMediaProjection(code, data)
        startCapture()
        return START_NOT_STICKY
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        thread = HandlerThread("price-action-capture").also { it.start() }
        val handler = Handler(thread!!.looper)
        reader = ImageReader.newInstance(
            metrics.widthPixels, metrics.heightPixels, PixelFormat.RGBA_8888, 2
        )
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
                stopSelf()
            }
        }, handler)
        display = projection?.createVirtualDisplay(
            "PriceActionAI", metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler
        )
        reader?.setOnImageAvailableListener({ src ->
            val image = src.acquireLatestImage() ?: return@setOnImageAvailableListener
            var bitmap: Bitmap? = null
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val stride = plane.rowStride
                val pixel = plane.pixelStride
                val padding = stride - pixel * image.width
                bitmap = Bitmap.createBitmap(
                    image.width + padding / pixel, image.height, Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(buffer)
                val chart = Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
                try {
                    val prefs = getSharedPreferences("price_action", MODE_PRIVATE)
                    if (prefs.getBoolean("forceFullAnalysis", false)) {
                        fullAnalysisRequested = true
                        fastPriceMonitor.reset()
                        prefs.edit().putBoolean("forceFullAnalysis", false).apply()
                    }

                    val nowMs = System.currentTimeMillis()

                    // Pair changes do not always produce a support/resistance break.
                    // Periodically re-read the visible chart so a newly selected pair
                    // cannot leave the scanner stuck on the previous pair's candle set.
                    if (!fullAnalysisRequested &&
                        nowMs - lastScheduledFullScanMs >= FULL_SCAN_REFRESH_MS
                    ) {
                        fullAnalysisRequested = true
                        fastPriceMonitor.reset()
                        prefs.edit()
                            .putString("direction", "WAIT")
                            .putInt("confidence", 0)
                            .putString("reasons", "Refreshing visible chart and candle data.")
                            .putString("reanalysisReason", "PERIODIC CHART REFRESH")
                            .apply()
                        updateHud("CHART REFRESH • RE-SCANNING")
                    }

                    // Refresh the signal once per new M1 minute. This prevents a
                    // previous CALL/PUT from remaining visible across later candles.
                    // The same existing candle engine and S/R analysis are reused.
                    val currentMinute = nowMs / 60000L
                    val lastSignalMinute = prefs.getLong("lastSignalMinute", 0L)
                    if (!fullAnalysisRequested && lastSignalMinute > 0L &&
                        currentMinute > lastSignalMinute
                    ) {
                        fullAnalysisRequested = true
                        prefs.edit()
                            .putString("direction", "WAIT")
                            .putInt("confidence", 0)
                            .putString("reasons", "New M1 candle detected. Refreshing signal.")
                            .putString("reanalysisReason", "NEW M1 CANDLE")
                            .apply()
                        updateHud("NEW M1 CANDLE • RE-ANALYZING")
                    }

                    if (fullAnalysisRequested && !ocrInProgress &&
                        nowMs - lastOcrAttemptMs >= OCR_INTERVAL_MS
                    ) {
                        // Full image/OCR/candle analysis runs only on first start,
                        // a confirmed S/R break, or an explicit user refresh.
                        fullAnalysisRequested = false
                        lastOcrAttemptMs = nowMs
                        lastScheduledFullScanMs = nowMs
                        ocrInProgress = true
                        val analysisBitmap = chart.copy(Bitmap.Config.ARGB_8888, false)
                        val imageForOcr = InputImage.fromBitmap(analysisBitmap, 0)
                        textRecognizer.process(imageForOcr)
                            .addOnSuccessListener { visionText ->
                                val axisLabels = visionText.textBlocks
                                    .flatMap { it.lines }
                                    .mapNotNull { line ->
                                        val textBounds = line.boundingBox ?: return@mapNotNull null
                                        val centerX = textBounds.exactCenterX()
                                        val centerY = textBounds.exactCenterY().toDouble()
                                        if (centerX < analysisBitmap.width * AXIS_LEFT_FRACTION ||
                                            centerX > analysisBitmap.width * AXIS_RIGHT_FRACTION ||
                                            centerY < analysisBitmap.height * 0.06 ||
                                            centerY > analysisBitmap.height * 0.92
                                        ) return@mapNotNull null
                                        val match = PRICE_LABEL_REGEX.find(
                                            line.text.replace(",", ".")
                                        ) ?: return@mapNotNull null
                                        val price = match.value.toDoubleOrNull()
                                            ?: return@mapNotNull null
                                        Triple(
                                            AxisPricePoint(centerY, price),
                                            textBounds.left,
                                            textBounds.right
                                        )
                                    }
                                val axisPoints = axisLabels.map { it.first }
                                val calibrationPrefs = getSharedPreferences(
                                    "price_action", MODE_PRIVATE
                                )
                                val roundStep = calibrationPrefs
                                    .getString("calibration_step", "0.005")
                                    ?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.005

                                // A new full scan must never reuse the previous pair/zoom geometry.
                                sampler.clearPlotBounds()
                                val detectedTop = axisPoints.minOfOrNull { it.y }
                                val detectedBottom = axisPoints.maxOfOrNull { it.y }
                                val axisLeft = axisLabels.minOfOrNull { it.second }

                                if (axisPoints.size >= 2 && detectedTop != null &&
                                    detectedBottom != null && axisLeft != null
                                ) {
                                    sampler.updatePlotBounds(
                                        left = (analysisBitmap.width *
                                            DEFAULT_PLOT_LEFT_FRACTION).toInt(),
                                        top = detectedTop.toInt(),
                                        right = axisLeft - AXIS_GAP_PX,
                                        bottom = detectedBottom.toInt(),
                                        width = analysisBitmap.width,
                                        height = analysisBitmap.height
                                    )
                                }

                                // If OCR cannot read the price axis, still establish the
                                // chart plot rectangle using safe chart-relative defaults.
                                if (sampler.plotBounds == null) {
                                    sampler.updatePlotBounds(
                                        left = (analysisBitmap.width * DEFAULT_PLOT_LEFT_FRACTION).toInt(),
                                        top = (analysisBitmap.height * DEFAULT_PLOT_TOP_FRACTION).toInt(),
                                        right = (analysisBitmap.width * DEFAULT_PLOT_RIGHT_FRACTION).toInt(),
                                        bottom = (analysisBitmap.height * DEFAULT_PLOT_BOTTOM_FRACTION).toInt(),
                                        width = analysisBitmap.width,
                                        height = analysisBitmap.height
                                    )
                                }

                                val plot = sampler.plotBounds
                                val fitted = if (plot != null) {
                                    PriceScaleCalibration.fromAxisLabels(
                                        axisPoints,
                                        plot.top.toDouble(),
                                        plot.bottom.toDouble(),
                                        roundStep
                                    )
                                } else null

                                // Manual values are used only when the user explicitly saved
                                // them. Old automatically cached prices are never reused.
                                val manualEnabled = calibrationPrefs
                                    .getBoolean("manual_calibration_enabled", false)
                                val savedTop = calibrationPrefs
                                    .getString("calibration_top", "")?.toDoubleOrNull()
                                val savedBottom = calibrationPrefs
                                    .getString("calibration_bottom", "")?.toDoubleOrNull()
                                val manualCalibration = if (
                                    manualEnabled && savedTop != null &&
                                    savedBottom != null && plot != null
                                ) {
                                    PriceScaleCalibration(
                                        topPrice = savedTop,
                                        bottomPrice = savedBottom,
                                        roundStep = roundStep,
                                        chartTopY = plot.top.toDouble(),
                                        chartBottomY = plot.bottom.toDouble()
                                    ).takeIf { it.isValid }
                                } else null

                                val realPriceCalibration = fitted != null || manualCalibration != null
                                // Relative calibration preserves correct screen Y placement when
                                // OCR is unavailable, without pretending normalized values are real prices.
                                val calibration = fitted ?: manualCalibration ?: plot?.let {
                                    PriceScaleCalibration(
                                        topPrice = 2.0,
                                        bottomPrice = 1.0,
                                        roundStep = roundStep,
                                        chartTopY = it.top.toDouble(),
                                        chartBottomY = it.bottom.toDouble()
                                    ).takeIf { it.isValid }
                                }

                                activeCalibration = calibration
                                calibrationPrefs.edit()
                                    .putInt("calibration_labels_detected", axisPoints.size)
                                    .putString(
                                        "calibration_status",
                                        when {
                                            fitted != null -> "AUTO CALIBRATED"
                                            manualCalibration != null -> "MANUAL PRICE SCALE"
                                            calibration != null -> "CHART RELATIVE • PRICE OCR UNAVAILABLE"
                                            else -> "CHART AREA NOT DETECTED"
                                        }
                                    )
                                    .apply()

                                // This is the only candle segmentation pass between
                                // full-analysis triggers. The final detected bar is live.
                                val candles = sampler.sample(analysisBitmap)
                                val closedCount = (candles.size - 1).coerceAtLeast(0)
                                calibrationPrefs.edit()
                                    .putString("scannerDiagnostics", sampler.diagnostics)
                                    .putInt("detectedCandles", candles.size)
                                    .putInt("closedCandles", closedCount)
                                    .putLong(
                                        "lastFullAnalysisMs",
                                        System.currentTimeMillis()
                                    )
                                    .apply()

                                if (closedCount >= MIN_CLOSED_CANDLES) {
                                    val rawClosed = candles[candles.lastIndex - 1]
                                    val rawHistory = candles.dropLast(2)
                                        .takeLast(MAX_HISTORY_CANDLES - 1)
                                    val closed = if (realPriceCalibration && calibration != null) {
                                        calibration.toRealPrice(rawClosed)
                                    } else rawClosed
                                    val history = if (realPriceCalibration && calibration != null) {
                                        rawHistory.map { calibration.toRealPrice(it) }
                                    } else rawHistory

                                    val signal = engine.analyze(
                                        closed, history, realPriceCalibration
                                    )
                                    val zones = levelAnalyzer.analyze(history + closed)
                                    activeLevels = zones
                                    fastPriceMonitor.reset()
                                    mainHandler.post {
                                        if (calibration != null) {
                                            levelOverlay?.update(
                                                zones, calibration, sampler.plotBounds
                                            )
                                        } else {
                                            levelOverlay?.clear()
                                        }
                                    }

                                    calibrationPrefs.edit()
                                        .putString(
                                            "supportZoneLower",
                                            zones.supportLower?.toString() ?: ""
                                        )
                                        .putString(
                                            "supportZoneUpper",
                                            zones.supportUpper?.toString() ?: ""
                                        )
                                        .putString(
                                            "resistanceZoneLower",
                                            zones.resistanceLower?.toString() ?: ""
                                        )
                                        .putString(
                                            "resistanceZoneUpper",
                                            zones.resistanceUpper?.toString() ?: ""
                                        )
                                        .putString("supportZoneWarning", zones.warning)
                                        .putString("direction", signal.direction.name)
                                        .putInt("confidence", signal.confidence)
                                        .putString(
                                            "reasons",
                                            signal.reasons.joinToString(" • ")
                                        )
                                        .putString("candleType", signal.candleType)
                                        .putString(
                                            "roundNumberEvent",
                                            signal.roundNumberEvent
                                        )
                                        .putBoolean(
                                            "roundNumberActive",
                                            realPriceCalibration
                                        )
                                        .putInt("buy", signal.buyingPressure)
                                        .putInt("sell", signal.sellingPressure)
                                        .putString(
                                            "supportLevel",
                                            signal.supportLevel?.toString() ?: ""
                                        )
                                        .putString(
                                            "resistanceLevel",
                                            signal.resistanceLevel?.toString() ?: ""
                                        )
                                        .putInt("supportStrength", signal.supportStrength)
                                        .putInt("resistanceStrength", signal.resistanceStrength)
                                        .putInt("supportTouches", signal.supportTouches)
                                        .putInt("resistanceTouches", signal.resistanceTouches)
                                        .putString("levelWarning", if (realPriceCalibration) signal.levelWarning else zones.warning + " • CHART-RELATIVE OVERLAY")
                                        .putLong(
                                            "lastSignalMinute",
                                            System.currentTimeMillis() / 60000L
                                        )
                                        .apply()
                                    updateHud(
                                        "FULL ANALYSIS • ${signal.direction.name} " +
                                            "${signal.confidence}% • ${closedCount} CLOSED"
                                    )
                                    // Do not run OCR/candle segmentation again until
                                    // a zone break or explicit refresh is requested.
                                } else {
                                    calibrationPrefs.edit()
                                        .putString("direction", "WAIT")
                                        .putInt("confidence", 0)
                                        .putString(
                                            "reasons",
                                            "Not enough closed candles: " +
                                                "$closedCount/$MIN_CLOSED_CANDLES"
                                        )
                                        .apply()
                                    updateHud(
                                        "WAIT • $closedCount/$MIN_CLOSED_CANDLES CLOSED CANDLES"
                                    )
                                    fullAnalysisRequested = true
                                }
                            }
                            .addOnFailureListener { error ->
                                prefs.edit()
                                    .putString(
                                        "calibration_status",
                                        "OCR ERROR: ${error.javaClass.simpleName}"
                                    )
                                    .apply()
                                fullAnalysisRequested = true
                            }
                            .addOnCompleteListener {
                                analysisBitmap.recycle()
                                ocrInProgress = false
                            }
                    } else if (!fullAnalysisRequested &&
                        nowMs - lastFastMonitorMs >= FAST_MONITOR_INTERVAL_MS
                    ) {
                        // Fast path: inspect only the live blue quote marker; no OCR,
                        // candle segmentation, indicators, or S/R recomputation.
                        lastFastMonitorMs = nowMs
                        val reading = fastPriceMonitor.read(
                            chart,
                            sampler.plotBounds,
                            activeCalibration,
                            activeLevels
                        )
                        if (reading.price != null) {
                            prefs.edit()
                                .putString("livePrice", reading.price.toString())
                                .putInt("livePriceMarkerY", reading.markerY ?: -1)
                                .putLong("lastFastMonitorMs", nowMs)
                                .apply()
                        }
                        when (reading.confirmedBreak) {
                            FastPriceMonitor.Break.SUPPORT -> {
                                fullAnalysisRequested = true
                                prefs.edit()
                                    .putString("reanalysisReason", "SUPPORT BREAK")
                                    .putString("direction", "WAIT")
                                    .putInt("confidence", 0)
                                    .putString(
                                        "reasons",
                                        "Support break confirmed. Refreshing chart analysis."
                                    )
                                    .apply()
                                updateHud("SUPPORT BREAK • RE-ANALYZING")
                            }
                            FastPriceMonitor.Break.RESISTANCE -> {
                                fullAnalysisRequested = true
                                prefs.edit()
                                    .putString("reanalysisReason", "RESISTANCE BREAK")
                                    .putString("direction", "WAIT")
                                    .putInt("confidence", 0)
                                    .putString(
                                        "reasons",
                                        "Resistance break confirmed. Refreshing chart analysis."
                                    )
                                    .apply()
                                updateHud("RESISTANCE BREAK • RE-ANALYZING")
                            }
                            FastPriceMonitor.Break.NONE -> Unit
                        }
                    }

                    prefs.edit()
                        .putBoolean("screenConnected", true)
                        .putLong("lastFrameMinute", System.currentTimeMillis() / 60000L)
                        .apply()
                } finally {
                    chart.recycle()
                }
            } catch (e: Throwable) {
                getSharedPreferences("price_action", MODE_PRIVATE).edit()
                    .putBoolean("screenConnected", false)
                    .putString(
                        "scannerDiagnostics",
                        "Capture error: ${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
                    ).apply()
            } finally {
                bitmap?.recycle()
                image.close()
            }
        }, handler)
    }

    private fun createHud() {
        if (Build.VERSION.SDK_INT < 26 || !android.provider.Settings.canDrawOverlays(this)) return
        mainHandler.post {
            if (hudView != null) return@post
            val view = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(12, 6, 12, 6)
                text = "PRICE ACTION AI • SCANNER ON"
                background = GradientDrawable().apply {
                    setColor(0xDD17212B.toInt())
                    cornerRadius = 18f
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 0
            }
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).addView(view, params)
                hudView = view
            }
        }
    }

    private fun createLevelOverlay() {
        if (Build.VERSION.SDK_INT < 26 || !android.provider.Settings.canDrawOverlays(this)) return
        mainHandler.post {
            if (levelOverlay != null) return@post
            val view = SupportResistanceOverlayView(this)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).addView(view, params)
                levelOverlay = view
            }
        }
    }

    private fun updateHud(value: String) {
        mainHandler.post { hudView?.text = "PRICE ACTION AI  •  $value" }
    }

    private fun stopCapture() {
        mainHandler.post {
            hudView?.let {
                runCatching {
                    (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
                }
            }
            hudView = null
            levelOverlay?.let { overlay ->
                runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(overlay) }
            }
            levelOverlay = null
        }
        reader?.setOnImageAvailableListener(null, null)
        display?.release()
        display = null
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        thread?.quitSafely()
        thread = null
    }

    override fun onDestroy() {
        getSharedPreferences("price_action", MODE_PRIVATE).edit()
            .putBoolean("screenConnected", false).apply()
        stopCapture()
        textRecognizer.close()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                "pa_capture", "Price Action screen capture", NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun notification(text: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, "pa_capture")
        } else {
            Notification.Builder(this)
        }
        return builder.setContentTitle("Price Action AI")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
    }

    companion object {
        private const val MIN_CLOSED_CANDLES = 15
        private const val MAX_HISTORY_CANDLES = 120
        private const val OCR_INTERVAL_MS = 2500L
        // Re-scan often enough to notice pair changes even when no S/R break occurs.
        private const val FULL_SCAN_REFRESH_MS = 12_000L
        private const val FAST_MONITOR_INTERVAL_MS = 250L
        private const val AXIS_LEFT_FRACTION = 0.80f
        private const val AXIS_RIGHT_FRACTION = 0.995f
        private const val DEFAULT_PLOT_LEFT_FRACTION = 0.04f
        private const val DEFAULT_PLOT_RIGHT_FRACTION = 0.82f
        private const val DEFAULT_PLOT_TOP_FRACTION = 0.14f
        private const val DEFAULT_PLOT_BOTTOM_FRACTION = 0.78f
        private const val AXIS_GAP_PX = 6
        private val PRICE_LABEL_REGEX = Regex("(?<!\\d)\\d{1,3}\\.\\d{3,8}(?!\\d)")
    }
}
