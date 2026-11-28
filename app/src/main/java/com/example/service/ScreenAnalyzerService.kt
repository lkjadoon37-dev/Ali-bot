package com.example.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.data.AnalyzerStateHolder
import com.example.vision.FrameAnalysisPipeline
import kotlinx.coroutines.runBlocking

class ScreenAnalyzerService : Service() {

  private var mediaProjection: MediaProjection? = null
  private var virtualDisplay: VirtualDisplay? = null
  private var imageReader: ImageReader? = null
  private var captureThread: HandlerThread? = null
  private var captureHandler: Handler? = null
  private val mainHandler = Handler(android.os.Looper.getMainLooper())
  private val pipeline = FrameAnalysisPipeline()
  private val notificationManager by lazy { SignalNotificationManager(applicationContext) }

  private val windowManager by lazy {
    getSystemService(Context.WINDOW_SERVICE) as WindowManager
  }

  private var hudView: ComposeView? = null
  private var hudParams: WindowManager.LayoutParams? = null
  private var hudLifecycleOwner: ServiceLifecycleOwner? = null

  private var lastProcessedMs = 0L
  private var isScanningActive = false

  private val projectionCallback =
    object : MediaProjection.Callback() {
      override fun onStop() {
        stopCaptureInternal()
      }
    }

  override fun onCreate() {
    super.onCreate()
    createChannel()
    startForeground(NOTIFICATION_ID, buildNotification("Monitoring chart screen"))
    val thread = HandlerThread("ScreenCaptureThread").apply { start() }
    captureThread = thread
    captureHandler = Handler(thread.looper)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START_SCAN -> {
        startForeground(NOTIFICATION_ID, buildNotification("Scanning screen..."))
        AnalyzerStateHolder.updateScanStatus { current ->
          current.copy(
            isScanning = true,
            statusMessage = "Starting live screen scan...",
          )
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
          } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
          }

        if (resultCode == Activity.RESULT_OK && resultData != null) {
          startProjection(resultCode, resultData)
          if (AnalyzerStateHolder.settings.value.hudEnabled && Settings.canDrawOverlays(this)) {
            mainHandler.post { showHud() }
          }
        } else {
          AnalyzerStateHolder.updateScanStatus { current ->
            current.copy(
              isScanning = false,
              statusMessage = "Screen capture permission not granted",
            )
          }
        }
      }

      ACTION_TOGGLE_HUD -> {
        startForeground(
          NOTIFICATION_ID,
          buildNotification(if (isScanningActive) "Scanning screen..." else "Service ready"),
        )
        mainHandler.post { toggleHud() }
      }

      ACTION_STOP_SCAN -> {
        mainHandler.post { hideHud() }
        stopCaptureInternal()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
      }
    }
    return START_STICKY
  }

  private fun toggleHud() {
    if (isHudShowing()) {
      hideHud()
    } else {
      showHud()
    }
  }

  private fun isHudShowing(): Boolean {
    return hudView?.parent != null && hudView?.visibility == View.VISIBLE
  }

  private fun showHud() {
    if (!Settings.canDrawOverlays(this)) {
      AnalyzerStateHolder.updateScanStatus { current ->
        current.copy(isHudVisible = false, statusMessage = "Overlay permission required")
      }
      return
    }

    if (hudView != null && hudParams != null) {
      hudView?.visibility = View.VISIBLE
      AnalyzerStateHolder.updateScanStatus { current -> current.copy(isHudVisible = true) }
      return
    }

    val overlayType =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
      }

    val params =
      WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 24
        y = 180
      }

    val lifecycleOwner = ServiceLifecycleOwner().apply {
      performRestore(null)
      handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
      handleLifecycleEvent(Lifecycle.Event.ON_START)
      handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    hudLifecycleOwner = lifecycleOwner

    var initialTouchX = 0f
    var initialTouchY = 0f
    var initialX = 0
    var initialY = 0

    val composeView =
      ComposeView(this).apply {
        setViewTreeLifecycleOwner(lifecycleOwner)
        setViewTreeSavedStateRegistryOwner(lifecycleOwner)
        setContent {
          FloatingHudContent(
            onClose = { mainHandler.post { hideHud() } },
            onStopScan = {
              mainHandler.post {
                hideHud()
                stopCaptureInternal()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
              }
            },
          )
        }
        setOnTouchListener { _, event ->
          when (event.action) {
            MotionEvent.ACTION_DOWN -> {
              initialX = params.x
              initialY = params.y
              initialTouchX = event.rawX
              initialTouchY = event.rawY
              false
            }
            MotionEvent.ACTION_MOVE -> {
              val dx = (event.rawX - initialTouchX).toInt()
              val dy = (event.rawY - initialTouchY).toInt()
              if (kotlin.math.abs(dx) > 6 || kotlin.math.abs(dy) > 6) {
                params.x = (initialX + dx).coerceAtLeast(0)
                params.y = (initialY + dy).coerceAtLeast(0)
                runCatching { windowManager.updateViewLayout(this, params) }
                true
              } else {
                false
              }
            }
            else -> false
          }
        }
      }

    runCatching {
      windowManager.addView(composeView, params)
      hudView = composeView
      hudParams = params
      AnalyzerStateHolder.updateScanStatus { current -> current.copy(isHudVisible = true) }
    }.onFailure {
      runCatching { lifecycleOwner.destroy() }
      hudLifecycleOwner = null
      hudView = null
      hudParams = null
      AnalyzerStateHolder.updateScanStatus { current ->
        current.copy(isHudVisible = false, statusMessage = "Failed to open HUD overlay")
      }
    }
  }

  private fun hideHud() {
    val view = hudView
    if (view != null) {
      runCatching { windowManager.removeView(view) }
    }
    hudView = null
    hudParams = null
    hudLifecycleOwner?.destroy()
    hudLifecycleOwner = null
    AnalyzerStateHolder.updateScanStatus { current -> current.copy(isHudVisible = false) }
  }

  private fun startProjection(resultCode: Int, resultData: Intent) {
    stopCaptureInternal()

    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    val projection = manager.getMediaProjection(resultCode, resultData)
    if (projection == null) {
      AnalyzerStateHolder.updateScanStatus { current ->
        current.copy(
          isScanning = false,
          statusMessage = "Unable to start MediaProjection",
        )
      }
      return
    }

    mediaProjection = projection
    projection.registerCallback(projectionCallback, captureHandler)

    val metrics = resources.displayMetrics
    val width = metrics.widthPixels.coerceAtLeast(360)
    val height = metrics.heightPixels.coerceAtLeast(640)
    val density = metrics.densityDpi

    val reader =
      ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener(
          { ir ->
            val image = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
              val now = System.currentTimeMillis()
              val interval = AnalyzerStateHolder.settings.value.scanIntervalMs.coerceAtLeast(500L)
              if (!isScanningActive || now - lastProcessedMs < interval) {
                return@setOnImageAvailableListener
              }
              lastProcessedMs = now

              val bitmap = imageToBitmap(image, width, height) ?: return@setOnImageAvailableListener
              val result =
                runBlocking {
                  pipeline.analyzeCapturedBitmap(bitmap = bitmap)
                }
              val dispatch =
                notificationManager.maybeNotifySignal(
                  result = result,
                  settings = AnalyzerStateHolder.settings.value,
                )
              mainHandler.post {
                AnalyzerStateHolder.recordResult(
                  result = result,
                  notificationSent = dispatch.notificationSent,
                  suppressedByCooldown = dispatch.suppressedByCooldown,
                  incrementFrameCount = true,
                )
              }
            } finally {
              image.close()
            }
          },
          captureHandler,
        )
      }
    imageReader = reader

    virtualDisplay =
      projection.createVirtualDisplay(
        "QuotexAnalyzerDisplay",
        width,
        height,
        density,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
        reader.surface,
        null,
        captureHandler,
      )

    isScanningActive = true
    AnalyzerStateHolder.updateScanStatus { current ->
      current.copy(
        isScanning = true,
        statusMessage = "Live screen scan active",
      )
    }
  }

  private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val rowPadding = rowStride - pixelStride * width

    val rawBitmap =
      Bitmap.createBitmap(
        width + rowPadding / pixelStride,
        height,
        Bitmap.Config.ARGB_8888,
      )
    buffer.rewind()
    rawBitmap.copyPixelsFromBuffer(buffer)

    return if (rowPadding == 0) {
      rawBitmap
    } else {
      val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
      rawBitmap.recycle()
      cropped
    }
  }

  private fun stopCaptureInternal() {
    isScanningActive = false
    AnalyzerStateHolder.updateScanStatus { current ->
      current.copy(
        isScanning = false,
        statusMessage = "Scanner Standby",
      )
    }
    virtualDisplay?.release()
    virtualDisplay = null
    imageReader?.close()
    imageReader = null
    runCatching {
      mediaProjection?.unregisterCallback(projectionCallback)
      mediaProjection?.stop()
    }
    mediaProjection = null
  }

  override fun onDestroy() {
    mainHandler.post { hideHud() }
    stopCaptureInternal()
    captureThread?.quitSafely()
    captureThread = null
    captureHandler = null
    super.onDestroy()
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

  private fun buildNotification(contentText: String): Notification {
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("Quotex Analyzer Running")
      .setContentText(contentText)
      .setSmallIcon(android.R.drawable.ic_menu_view)
      .build()
  }

  private class ServiceLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
      get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
      get() = savedStateRegistryController.savedStateRegistry

    fun performRestore(savedState: Bundle?) {
      savedStateRegistryController.performRestore(savedState)
    }

    fun handleLifecycleEvent(event: Lifecycle.Event) {
      lifecycleRegistry.handleLifecycleEvent(event)
    }

    fun destroy() {
      lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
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
