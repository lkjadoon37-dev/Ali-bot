package com.priceaction.ai.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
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
import com.priceaction.ai.Candle
import com.priceaction.ai.Direction
import com.priceaction.ai.Signal
import com.priceaction.ai.analysis.PriceActionEngine
import com.priceaction.ai.analysis.SignalOutcomeEvaluator
import com.priceaction.ai.analysis.PriceLevelAnalyzer
import com.priceaction.ai.analysis.PriceScaleCalibration
import com.priceaction.ai.analysis.PriceLevelSnapshot
import com.priceaction.ai.analysis.AxisPricePoint
import com.priceaction.ai.analysis.SwingStructureAnalyzer
import com.priceaction.ai.analysis.SwingMark
import com.priceaction.ai.analysis.SmartMoneyConceptAnalyzer
import org.json.JSONArray
import org.json.JSONObject

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val fastPriceMonitor = FastPriceMonitor()
    @Volatile private var activeLevels = PriceLevelSnapshot()
    @Volatile private var fullAnalysisRequested = false
    @Volatile private var pendingSignalMinute = -1L
    @Volatile private var lastQueuedSignalMinute = -1L
    private var lastFastMonitorMs = 0L
    private var hudView: TextView? = null
    private var levelOverlay: SupportResistanceOverlayView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sampler = ScreenCandleSampler()
    private val engine = PriceActionEngine()
    // Reused across completed M1 candles so the overlay can apply zone hysteresis.
    private val levelAnalyzer = PriceLevelAnalyzer()
    private val swingAnalyzer = SwingStructureAnalyzer()
    private val smartMoneyAnalyzer = SmartMoneyConceptAnalyzer()
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var lastOcrAttemptMs = 0L
    @Volatile private var ocrInProgress = false
    @Volatile private var activeCalibration: PriceScaleCalibration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startupPrefs = getSharedPreferences("price_action", MODE_PRIVATE)
        val startupMinute = System.currentTimeMillis() / 60000L
        val persistedSignalMinute = startupPrefs.getLong("lastSignalMinute", 0L)
        // Older builds stored the processing minute rather than the closed-candle minute.
        val normalizedSignalMinute = minOf(persistedSignalMinute, (startupMinute - 1L).coerceAtLeast(0L))
        lastQueuedSignalMinute = normalizedSignalMinute
        startupPrefs.edit()
            .putBoolean("screenConnected", false)
            .putLong("lastSignalMinute", normalizedSignalMinute)
            .putString("direction", "WAIT")
            .putString("signalOutput", "NO TRADE")
            .putInt("confidence", 0)
            .putString("analysisStage", "WAITING FOR NEXT CONFIRMED M1 CLOSE")
            .apply()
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
                    val nowMs = System.currentTimeMillis()
                    val currentMinute = nowMs / 60000L
                    val justClosedMinute = currentMinute - 1L
                    val millisIntoCurrentMinute = nowMs % 60000L

                    // Only a fully closed M1 candle may start screenshot analysis.
                    // Manual refresh requests are deferred to this same close boundary.
                    if (justClosedMinute > lastQueuedSignalMinute &&
                        millisIntoCurrentMinute >= POST_CLOSE_CAPTURE_DELAY_MS
                    ) {
                        pendingSignalMinute = justClosedMinute
                        lastQueuedSignalMinute = justClosedMinute
                        fullAnalysisRequested = true
                        fastPriceMonitor.reset()
                        prefs.edit()
                            .putBoolean("forceFullAnalysis", false)
                            .putString("direction", "WAIT")
                            .putString("signalOutput", "NO TRADE")
                            .putInt("confidence", 0)
                            .putString("analysisStage", "M1 CANDLE CLOSED • SCREENSHOT QUEUED")
                            .putString("reasons", "M1 candle closed. Waiting to capture the post-close chart frame.")
                            .putString("reanalysisReason", "M1 CANDLE CLOSE")
                            .putLong("capturedClosedMinute", justClosedMinute)
                            .apply()
                        updateHud("M1 CLOSE • SCREENSHOT QUEUED")
                    }
                    if (fullAnalysisRequested && !ocrInProgress &&
                        nowMs - lastOcrAttemptMs >= OCR_INTERVAL_MS
                    ) {
                        // This branch is entered only for a minute that has fully closed.
                        fullAnalysisRequested = false
                        lastOcrAttemptMs = nowMs
                        val signalMinute = pendingSignalMinute
                        ocrInProgress = true
                        val analysisBitmap = chart.copy(Bitmap.Config.ARGB_8888, false)
                        prefs.edit()
                            .putString("analysisStage", "AUTO SCREENSHOT CAPTURED • CHART OCR / ANALYSIS IN PROGRESS")
                            .putLong("analysisScreenshotMs", nowMs)
                            .apply()
                        updateHud("SCREENSHOT CAPTURED • ANALYZING CLOSED M1")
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
                                        val price = PriceAxisLabelParser.parse(line.text)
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

                                var coordinateBoundsFromOcr = false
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
                                    coordinateBoundsFromOcr = sampler.plotBounds?.isValid == true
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
                                val coordinateCalibrationVerified =
                                    coordinateBoundsFromOcr && fitted != null && axisPoints.size >= 2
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
                                    .putBoolean("coordinate_calibration_verified", coordinateCalibrationVerified)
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

                                // Segment the captured post-close screenshot. The rightmost
                                // candle is the newly forming bar; the prior bar is closed.
                                calibrationPrefs.edit()
                                    .putString("analysisStage", "CHART ANALYSIS • CANDLE / STRUCTURE / S-R")
                                    .apply()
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

                                    val analysisCandles = history + closed
                                    val cooldownKey = cooldownPreferenceKey(calibrationPrefs)
                                    val cooldownActive = calibrationPrefs.getLong(
                                        cooldownKey, 0L
                                    ) >= signalMinute
                                    val signal = engine.analyze(
                                        closed, history, realPriceCalibration,
                                        ocrLabelsCount = axisPoints.size,
                                        coordinateCalibrationVerified = coordinateCalibrationVerified,
                                        cooldownActive = cooldownActive
                                    )
                                    // The signal is produced after the previous M1 candle closes.
                                    // The rightmost sampled candle is the new M1 candle; its open
                                    // is the entry reference for evaluating this signal next minute.
                                    val formingCandle = candles.last()
                                    val nextOpenCandle = if (realPriceCalibration && calibration != null) {
                                        calibration.toRealPrice(formingCandle)
                                    } else {
                                        formingCandle
                                    }
                                    recordSignalOutcomeAndQueue(
                                        calibrationPrefs, signalMinute, closed, nextOpenCandle, signal,
                                        realPriceCalibration
                                    )
                                    val zones = levelAnalyzer.analyze(analysisCandles)
                                    val swings = swingAnalyzer.analyze(analysisCandles)
                                    val smcZones = smartMoneyAnalyzer.analyze(analysisCandles)
                                    activeLevels = zones
                                    fastPriceMonitor.reset()
                                    mainHandler.post {
                                        if (calibration != null) {
                                            levelOverlay?.update(
                                                zones, calibration, sampler.plotBounds,
                                                swings, analysisCandles.size, smcZones,
                                                sampler.candleCentersX.dropLast(1)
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
                                        .putString("signalOutput", if (signal.direction.name == "WAIT") "NO TRADE" else signal.direction.name)
                                        .putString("analysisStage", "FINAL SIGNAL • " + if (signal.direction.name == "WAIT") "NO TRADE" else signal.direction.name)
                                        .putString("swingHighs", formatSwingMarks(swings.regularSwingHighs + listOfNotNull(swings.extremeSwingHigh), realPriceCalibration))
                                        .putString("swingLows", formatSwingMarks(swings.regularSwingLows + listOfNotNull(swings.extremeSwingLow), realPriceCalibration))
                                        .putString("extremeSwingHigh", formatSwingMark(swings.extremeSwingHigh, realPriceCalibration))
                                        .putString("extremeSwingLow", formatSwingMark(swings.extremeSwingLow, realPriceCalibration))
                                        .putString("swingStructureSummary", swings.summary)
                                        .putInt("fvgZones", smcZones.count { it.kind == "FVG" })
                                        .putInt("orderBlockZones", smcZones.count { it.kind == "OB" })
                                        .putString("smartMoneySummary", smcZones.joinToString(" | ") { "${it.direction} ${it.kind} ${it.status}" }.ifBlank { "No confirmed FVG / OB" })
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
                                        .putLong("lastSignalMinute", signalMinute)
                                        .apply()
                                    val signalBasis = signal.reasons.firstOrNull { it.startsWith("SIGNAL BASIS:") }
                                        ?: signal.reasons.firstOrNull().orEmpty()
                                    calibrationPrefs.edit().putString("signalBasis", signalBasis).apply()
                                    updateHud(
                                        "FINAL SIGNAL • " + (if (signal.direction.name == "WAIT") "NO TRADE" else signal.direction.name) +
                                            " • ${signal.confidence}%\nREASON: " + signalBasis
                                    )
                                    // The next signal is queued only by the next M1 close.
                                } else {
                                    val insufficientHistoryReason =
                                        "Not enough closed candles: $closedCount/$MIN_CLOSED_CANDLES"
                                    appendTradeAudit(calibrationPrefs, buildTradeAuditRecord(
                                        prefs = calibrationPrefs,
                                        timestampMillis = signalMinute * 60000L,
                                        direction = "NO_TRADE",
                                        entryPrice = null,
                                        exitPrice = null,
                                        outcome = "NO_TRADE",
                                        reasons = insufficientHistoryReason,
                                        suppressionReasons = listOf(insufficientHistoryReason)
                                    ))
                                    calibrationPrefs.edit()
                                        .putString("direction", "WAIT")
                                        .putString("signalOutput", "NO TRADE")
                                        .putString("analysisStage", "POST-CLOSE ANALYSIS • NOT ENOUGH CLOSED CANDLES")
                                        .putInt("confidence", 0)
                                        .putLong("lastSignalMinute", signalMinute)
                                        .putString(
                                            "reasons",
                                            "Not enough closed candles: " +
                                                "$closedCount/$MIN_CLOSED_CANDLES"
                                        )
                                        .apply()
                                    updateHud(
                                        "WAIT • $closedCount/$MIN_CLOSED_CANDLES CLOSED CANDLES"
                                    )
                                    if (pendingSignalMinute <= signalMinute) fullAnalysisRequested = false
                                }
                            }
                            .addOnFailureListener { error ->
                                appendTradeAudit(prefs, buildTradeAuditRecord(
                                    prefs = prefs,
                                    timestampMillis = signalMinute * 60000L,
                                    direction = "NO_TRADE",
                                    entryPrice = null,
                                    exitPrice = null,
                                    outcome = "NO_TRADE",
                                    reasons = "OCR analysis failed: ${error.javaClass.simpleName}",
                                    suppressionReasons = listOf("OCR analysis failed; no signal permitted")
                                ))
                                prefs.edit()
                                    .putString(
                                        "calibration_status",
                                        "OCR ERROR: ${error.javaClass.simpleName}"
                                    )
                                    .putString("direction", "WAIT")
                                    .putString("signalOutput", "NO TRADE")
                                    .putString("analysisStage", "POST-CLOSE ANALYSIS FAILED • WAITING FOR NEXT M1 CLOSE")
                                    .putInt("confidence", 0)
                                    .putLong("lastSignalMinute", signalMinute)
                                    .apply()
                                if (pendingSignalMinute <= signalMinute) fullAnalysisRequested = false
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
                                prefs.edit()
                                    .putString("reanalysisReason", "SUPPORT BREAK • NEXT M1 CLOSE")
                                    .putString("intrabarStructureEvent", "SUPPORT BREAK DETECTED • SIGNAL HELD UNTIL M1 CLOSE")
                                    .apply()
                                updateHud("SUPPORT BREAK • WAITING FOR M1 CLOSE")
                            }
                            FastPriceMonitor.Break.RESISTANCE -> {
                                prefs.edit()
                                    .putString("reanalysisReason", "RESISTANCE BREAK • NEXT M1 CLOSE")
                                    .putString("intrabarStructureEvent", "RESISTANCE BREAK DETECTED • SIGNAL HELD UNTIL M1 CLOSE")
                                    .apply()
                                updateHud("RESISTANCE BREAK • WAITING FOR M1 CLOSE")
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
                maxLines = 2
                setPadding(12, 8, 12, 8)
                textSize = 11f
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

    private fun recordSignalOutcomeAndQueue(
        prefs: SharedPreferences,
        signalMinute: Long,
        closedCandle: Candle,
        nextOpenCandle: Candle,
        newSignal: Signal,
        pricesCalibrated: Boolean
    ) {
        val pendingDirectionName = prefs.getString("pendingDirection", Direction.WAIT.name)
            ?: Direction.WAIT.name
        val pendingEntryMinute = prefs.getLong("pendingEntryMinute", -1L)

        if (pendingDirectionName == Direction.CALL.name || pendingDirectionName == Direction.PUT.name) {
            if (pendingEntryMinute == signalMinute) {
                val entryPrice = prefs.getString("pendingEntryPrice", null)?.toDoubleOrNull()
                val pendingDirection = Direction.valueOf(pendingDirectionName)
                val entryWasCalibrated = prefs.getBoolean("pendingPriceCalibrated", false)
                val outcome = if (pricesCalibrated && entryWasCalibrated) {
                    entryPrice?.let { SignalOutcomeEvaluator.evaluate(pendingDirection, it, closedCandle.close) }
                } else null
                if (entryPrice != null && outcome != null) {
                    val wins = prefs.getInt("wins", 0) + if (outcome.name == "WIN") 1 else 0
                    val losses = prefs.getInt("losses", 0) + if (outcome.name == "LOSS") 1 else 0
                    val draws = prefs.getInt("draws", 0) + if (outcome.name == "DRAW") 1 else 0
                    val winStreak = if (outcome.name == "WIN") prefs.getInt("winStreak", 0) + 1 else 0
                    val lossStreak = if (outcome.name == "LOSS") prefs.getInt("lossStreak", 0) + 1 else 0
                    val bestWinStreak = maxOf(prefs.getInt("bestWinStreak", 0), winStreak)
                    val bestLossStreak = maxOf(prefs.getInt("bestLossStreak", 0), lossStreak)
                    val signalTime = android.text.format.DateFormat.format(
                        "HH:mm", prefs.getLong("pendingSignalMinute", signalMinute - 1L) * 60000L
                    )
                    val resultTime = android.text.format.DateFormat.format("HH:mm", signalMinute * 60000L)
                    val entryText = String.format(java.util.Locale.US, "%.6f", entryPrice)
                    val closeText = String.format(java.util.Locale.US, "%.6f", closedCandle.close)
                    val resultLine = "$signalTime $pendingDirectionName → $resultTime ${outcome.name}  $entryText → $closeText"
                    val auditReasons = prefs.getString("pendingAuditReasons", "").orEmpty()
                    appendTradeAudit(prefs, buildTradeAuditRecord(
                        prefs = prefs,
                        timestampMillis = prefs.getLong("pendingSignalMinute", signalMinute - 1L) * 60000L,
                        direction = pendingDirectionName,
                        entryPrice = entryPrice,
                        exitPrice = closedCandle.close,
                        outcome = outcome.name,
                        reasons = auditReasons,
                        suppressionReasons = emptyList()
                    ))
                    if (lossStreak >= 2) {
                        prefs.edit().putLong(cooldownPreferenceKey(prefs), signalMinute + 2L).apply()
                    }
                    val oldLines = prefs.getString("recentResults", "").orEmpty()
                        .split("\n").filter { it.isNotBlank() }
                    val recentResults = (listOf(resultLine) + oldLines).take(12).joinToString("\n")
                    prefs.edit()
                        .putInt("wins", wins)
                        .putInt("losses", losses)
                        .putInt("draws", draws)
                        .putInt("resolvedSignals", wins + losses + draws)
                        .putInt("winStreak", winStreak)
                        .putInt("lossStreak", lossStreak)
                        .putInt("bestWinStreak", bestWinStreak)
                        .putInt("bestLossStreak", bestLossStreak)
                        .putString("lastOutcome", outcome.name)
                        .putString("lastOutcomeDetails", resultLine)
                        .putString("recentResults", recentResults)
                        .apply()
                } else {
                    // No trustworthy same-scale entry/exit pair: exclude it from win rate.
                    val auditReasons = prefs.getString("pendingAuditReasons", "").orEmpty()
                    appendTradeAudit(prefs, buildTradeAuditRecord(
                        prefs = prefs,
                        timestampMillis = prefs.getLong("pendingSignalMinute", signalMinute - 1L) * 60000L,
                        direction = pendingDirectionName,
                        entryPrice = entryPrice,
                        exitPrice = null,
                        outcome = "UNVERIFIED",
                        reasons = auditReasons,
                        suppressionReasons = listOf("Outcome excluded: price calibration or comparable entry/exit unavailable")
                    ))
                    prefs.edit().putInt("missedSignals", prefs.getInt("missedSignals", 0) + 1).apply()
                }
                clearPendingSignal(prefs)
            } else if (pendingEntryMinute >= 0L && pendingEntryMinute < signalMinute) {
                // The next closed candle was missed (for example, the scanner was stopped).
                // Do not invent a WIN or LOSS from a later candle.
                prefs.edit().putInt("missedSignals", prefs.getInt("missedSignals", 0) + 1).apply()
                clearPendingSignal(prefs)
            }
        }

        if (newSignal.direction != Direction.WAIT && nextOpenCandle.open.isFinite()) {
            prefs.edit()
                .putString("pendingAuditReasons", newSignal.reasons.joinToString(" • "))
                .putString("pendingDirection", newSignal.direction.name)
                .putString("pendingEntryPrice", nextOpenCandle.open.toString())
                .putLong("pendingEntryMinute", signalMinute + 1L)
                .putLong("pendingSignalMinute", signalMinute)
                .putInt("pendingConfidence", newSignal.confidence)
                .putBoolean("pendingPriceCalibrated", pricesCalibrated)
                .apply()
        } else {
            if (newSignal.direction == Direction.WAIT) {
                appendTradeAudit(prefs, buildTradeAuditRecord(
                    prefs = prefs,
                    timestampMillis = signalMinute * 60000L,
                    direction = "NO_TRADE",
                    entryPrice = null,
                    exitPrice = null,
                    outcome = "NO_TRADE",
                    reasons = newSignal.reasons.joinToString(" • "),
                    suppressionReasons = newSignal.reasons
                ))
            }
            clearPendingSignal(prefs)
        }
    }

    private fun cooldownPreferenceKey(prefs: SharedPreferences): String {
        val symbol = (prefs.getString("instrumentSymbol", "UNKNOWN") ?: "UNKNOWN")
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
        return "cooldownUntilMinute_$symbol"
    }

    private fun buildTradeAuditRecord(
        prefs: SharedPreferences,
        timestampMillis: Long,
        direction: String,
        entryPrice: Double?,
        exitPrice: Double?,
        outcome: String,
        reasons: String,
        suppressionReasons: List<String>
    ): JSONObject {
        val confirmation = Regex("BUY (\\d+)/6, SELL (\\d+)/6").find(reasons)
        val buyVotes = confirmation?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val sellVotes = confirmation?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        val flags = reasons.split(" • ").filter {
            val upper = it.uppercase()
            listOf("FVG", "ORDER BLOCK", " OB ", "SWING", "SUPPORT", "RESISTANCE", "STRUCTURE").any(upper::contains)
        }.distinct()
        val flagArray = JSONArray().apply { flags.forEach { put(it) } }
        val suppressionArray = JSONArray().apply { suppressionReasons.forEach { put(it) } }
        return JSONObject()
            .put("symbol", prefs.getString("instrumentSymbol", "UNKNOWN") ?: "UNKNOWN")
            .put("timestampMillis", timestampMillis)
            .put("direction", direction)
            .put("entry", entryPrice ?: JSONObject.NULL)
            .put("exitNextClose", exitPrice ?: JSONObject.NULL)
            .put("outcome", outcome)
            .put("sameCandleConfirmationCount", maxOf(buyVotes, sellVotes))
            .put("buyConfirmations", buyVotes)
            .put("sellConfirmations", sellVotes)
            .put("activeStructureFlags", flagArray)
            .put("suppressionReasons", suppressionArray)
            .put("reasons", reasons)
    }

    private fun appendTradeAudit(prefs: SharedPreferences, record: JSONObject) {
        val old = prefs.getString("tradeAuditLog", "").orEmpty()
            .split("\n").filter { it.isNotBlank() }.takeLast(99)
        prefs.edit().putString("tradeAuditLog", (old + record.toString()).joinToString("\n")).apply()
    }

    private fun clearPendingSignal(prefs: SharedPreferences) {
        prefs.edit()
            .putString("pendingDirection", Direction.WAIT.name)
            .remove("pendingEntryPrice")
            .remove("pendingEntryMinute")
            .remove("pendingSignalMinute")
            .remove("pendingConfidence")
            .remove("pendingPriceCalibrated")
            .remove("pendingAuditReasons")
            .apply()
    }

    private fun formatSwingMark(mark: SwingMark?, calibrated: Boolean): String {
        if (mark == null) return "Not detected"
        val price = if (calibrated) String.format(java.util.Locale.US, "%.6f", mark.price) else "chart-relative"
        return mark.kind + " " + price + " • " + mark.structure + " • " + mark.bias + " • " + mark.context
    }

    private fun formatSwingMarks(marks: List<SwingMark>, calibrated: Boolean): String {
        if (marks.isEmpty()) return "No confirmed pivots"
        return marks.joinToString(" | ") { formatSwingMark(it, calibrated) }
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
        private const val POST_CLOSE_CAPTURE_DELAY_MS = 1500L
        private const val FAST_MONITOR_INTERVAL_MS = 250L
        private const val AXIS_LEFT_FRACTION = 0.80f
        private const val AXIS_RIGHT_FRACTION = 0.995f
        private const val DEFAULT_PLOT_LEFT_FRACTION = 0.04f
        private const val DEFAULT_PLOT_RIGHT_FRACTION = 0.82f
        private const val DEFAULT_PLOT_TOP_FRACTION = 0.14f
        private const val DEFAULT_PLOT_BOTTOM_FRACTION = 0.78f
        private const val AXIS_GAP_PX = 6
    }
}
