package com.example.service

import android.app.Activity
import android.app.NotificationManager
import android.app.Service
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
import android.util.DisplayMetrics
import android.view.WindowManager
import com.example.data.AnalyzerStateHolder
import com.example.vision.FrameAnalysisPipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ScreenAnalyzerService : Service() {

  companion object {
    const val ACTION_START_SCAN = "com.example.action.START_SCAN"
    const val ACTION_STOP_SCAN = "com.example.action.STOP_SCAN"
    const val ACTION_TOGGLE_HUD = "com.example.action.TOGGLE_HUD"
    const val ACTION_SHOW_HUD_ONLY = "com.example.action.SHOW_HUD_ONLY"

    const val EXTRA_RESULT_CODE = "extra_result_code"
    const val EXTRA_RESULT_DATA = "extra_result_data"
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val pipeline = FrameAnalysisPipeline()

  private lateinit var notificationManagerHelper: SignalNotificationManager
  private lateinit var hudController: FloatingHudController

  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private var captureThread: HandlerThread? = null
  private var captureHandler: Handler? = null
  private var scanLoopJob: Job? = null

  private val projectionCallback =
    object : MediaProjection.Callback() {
      override fun onStop() {
        stopProjectionResources()
        AnalyzerStateHolder.updateScanStatus {
          it.copy(isScanning = false, statusMessage = "Screen capture stopped by system")
        }
        stopSelf()
      }
    }

  override fun onCreate() {
    super.onCreate()
    notificationManagerHelper = SignalNotificationManager(this)
    hudController =
      FloatingHudController(
        context = this,
        onRequestStopScan = {
          stopProjectionResources()
          hudController.hide()
          stopSelf()
        },
      )
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP_SCAN -> {
        stopProjectionResources()
        hudController.hide()
        AnalyzerStateHolder.updateScanStatus {
          it.copy(isScanning = false, statusMessage = "Live scan stopped")
        }
        stopSelf()
        return START_NOT_STICKY
      }

      ACTION_TOGGLE_HUD -> {
        if (hudController.isShowing()) {
          hudController.hide()
        } else {
          hudController.show()
        }
        return START_STICKY
      }

      ACTION_SHOW_HUD_ONLY -> {
        hudController.show()
        return START_STICKY
      }

      ACTION_START_SCAN -> {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
          } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
          }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
          AnalyzerStateHolder.updateScanStatus {
            it.copy(isScanning = false, statusMessage = "Screen capture permission denied")
          }
          stopSelf()
          return START_NOT_STICKY
        }

        startForegroundProjectionService()
        startMediaProjectionCapture(resultCode, resultData)
        return START_STICKY
      }
    }
    return START_NOT_STICKY
  }

  private fun startForegroundProjectionService() {
    val notification = notificationManagerHelper.buildForegroundNotification()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        SignalNotificationManager.SERVICE_NOTIFICATION_ID,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
      )
    } else {
      startForeground(SignalNotificationManager.SERVICE_NOTIFICATION_ID, notification)
    }
  }

  private fun startMediaProjectionCapture(resultCode: Int, data: Intent) {
    stopProjectionResources()

    val projectionManager =
      getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    val projection = projectionManager.getMediaProjection(resultCode, data)
    if (projection == null) {
      AnalyzerStateHolder.updateScanStatus {
        it.copy(isScanning = false, statusMessage = "Unable to initialize MediaProjection")
      }
      stopSelf()
      return
    }

    mediaProjection = projection
    val thread = HandlerThread("QuotexScreenCapture").apply { start() }
    captureThread = thread
    val handler = Handler(thread.looper)
    captureHandler = handler

    projection.registerCallback(projectionCallback, handler)

    val (width, height, densityDpi) = computeCaptureDimensions()
    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    imageReader = reader

    virtualDisplay =
      projection.createVirtualDisplay(
        "QuotexM1AnalyzerDisplay",
        width,
        height,
        densityDpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
        reader.surface,
        null,
        handler,
      )

    if (AnalyzerStateHolder.settings.value.hudEnabled && hudController.canDrawOverlay()) {
      serviceScope.launch(Dispatchers.Main) { hudController.show() }
    }

    AnalyzerStateHolder.updateScanStatus {
      it.copy(isScanning = true, statusMessage = "Live MediaProjection scanning active")
    }

    startAnalysisLoop(reader)
  }

  private fun startAnalysisLoop(reader: ImageReader) {
    scanLoopJob?.cancel()
    scanLoopJob =
      serviceScope.launch {
        while (isActive) {
          val settings = AnalyzerStateHolder.settings.value
          val frameBitmap = acquireLatestBitmap(reader)
          if (frameBitmap != null) {
            try {
              val result = pipeline.analyzeLiveBitmap(frameBitmap)
              val dispatch =
                notificationManagerHelper.maybeNotifySignal(
                  result = result,
                  settings = settings,
                )
              AnalyzerStateHolder.recordResult(
                result = result,
                notificationSent = dispatch.notificationSent,
                suppressedByCooldown = dispatch.suppressedByCooldown,
                incrementFrameCount = true,
              )
              updateForegroundSummary(
                "${result.pairName} • ${result.signal.label} (${result.confidencePercent}%)"
              )
            } catch (_: Throwable) {
              // Keep service resilient on transient frame read failures
            }
          }
          delay(settings.scanIntervalMs.coerceIn(600L, 4000L))
        }
      }
  }

  private fun acquireLatestBitmap(reader: ImageReader): Bitmap? {
    var image: Image? = null
    return try {
      image = reader.acquireLatestImage() ?: return null
      val plane = image.planes.firstOrNull() ?: return null
      val buffer = plane.buffer
      val pixelStride = plane.pixelStride
      val rowStride = plane.rowStride
      val rowPadding = rowStride - pixelStride * image.width

      val rawBitmap =
        Bitmap.createBitmap(
          image.width + rowPadding / pixelStride,
          image.height,
          Bitmap.Config.ARGB_8888,
        )
      rawBitmap.copyPixelsFromBuffer(buffer)

      if (rowPadding == 0) {
        rawBitmap
      } else {
        Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height).also {
          rawBitmap.recycle()
        }
      }
    } catch (_: Throwable) {
      null
    } finally {
      runCatching { image?.close() }
    }
  }

  private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val rawW: Int
    val rawH: Int
    val density: Int

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val bounds = wm.currentWindowMetrics.bounds
      rawW = bounds.width().coerceAtLeast(720)
      rawH = bounds.height().coerceAtLeast(1280)
      density = resources.displayMetrics.densityDpi
    } else {
      val metrics = DisplayMetrics()
      @Suppress("DEPRECATION")
      wm.defaultDisplay.getRealMetrics(metrics)
      rawW = metrics.widthPixels.coerceAtLeast(720)
      rawH = metrics.heightPixels.coerceAtLeast(1280)
      density = metrics.densityDpi
    }

    // Scale to max 960px on shorter/target edge for fast OCR & CV without OOM
    val scale = (960f / maxOf(rawW, rawH)).coerceAtMost(1f)
    val targetW = ((rawW * scale).toInt() / 2) * 2
    val targetH = ((rawH * scale).toInt() / 2) * 2
    return Triple(targetW.coerceAtLeast(360), targetH.coerceAtLeast(640), density)
  }

  private fun updateForegroundSummary(summary: String) {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.notify(
      SignalNotificationManager.SERVICE_NOTIFICATION_ID,
      notificationManagerHelper.buildForegroundNotification(summary),
    )
  }

  private fun stopProjectionResources() {
    scanLoopJob?.cancel()
    scanLoopJob = null
    runCatching { virtualDisplay?.release() }
    virtualDisplay = null
    runCatching { imageReader?.close() }
    imageReader = null
    runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
    runCatching { mediaProjection?.stop() }
    mediaProjection = null
    runCatching { captureThread?.quitSafely() }
    captureThread = null
    captureHandler = null
  }

  override fun onDestroy() {
    stopProjectionResources()
    hudController.hide()
    AnalyzerStateHolder.updateScanStatus { it.copy(isScanning = false) }
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null
}
