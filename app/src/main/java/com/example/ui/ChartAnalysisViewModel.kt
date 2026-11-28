package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.analysis.SignalEngine
import com.example.data.AnalyzerStateHolder
import com.example.data.SettingsRepository
import com.example.model.AnalyzerMode
import com.example.model.AnalyzerSettings
import com.example.model.OcrFrameReading
import com.example.model.SampleScenarioType
import com.example.model.ScanStatus
import com.example.model.SignalAnalysisResult
import com.example.model.SignalLogEntry
import com.example.model.ThemePreference
import com.example.service.NotificationDispatchResult
import com.example.service.ScreenAnalyzerService
import com.example.service.SignalNotificationManager
import com.example.vision.CandlestickVisionExtractor
import com.example.vision.FrameAnalysisPipeline
import com.example.vision.FrameOcrParser
import com.example.vision.OcrTextElement
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class PermissionSnapshot(
  val overlayGranted: Boolean = false,
  val notificationsGranted: Boolean = true,
)

/**
 * Coordinates projected chart frame OCR via ML Kit TextRecognition,
 * candlestick parsing, and SignalEngine (EMA 9/21, Bollinger Bands, S/R) analysis.
 */
class ChartAnalysisViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext = application.applicationContext
  private val settingsRepository = SettingsRepository(appContext)
  private val signalEngine = SignalEngine()
  private val ocrParser = FrameOcrParser()
  private val visionExtractor = CandlestickVisionExtractor()
  private val pipeline = FrameAnalysisPipeline(ocrParser, visionExtractor, signalEngine)
  private val notificationManager = SignalNotificationManager(appContext)

  private val textRecognizer: TextRecognizer by lazy {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
  }

  val latestResult: StateFlow<SignalAnalysisResult?> = AnalyzerStateHolder.latestResult
  val signalHistory: StateFlow<List<SignalLogEntry>> = AnalyzerStateHolder.signalHistory
  val scanStatus: StateFlow<ScanStatus> = AnalyzerStateHolder.scanStatus
  val settings: StateFlow<AnalyzerSettings> = AnalyzerStateHolder.settings

  private val _latestOcrReading = MutableStateFlow<OcrFrameReading?>(null)
  val latestOcrReading: StateFlow<OcrFrameReading?> = _latestOcrReading.asStateFlow()

  private val _isAnalyzingFrame = MutableStateFlow(false)
  val isAnalyzingFrame: StateFlow<Boolean> = _isAnalyzingFrame.asStateFlow()

  private val _permissionSnapshot = MutableStateFlow(PermissionSnapshot())
  val permissionSnapshot: StateFlow<PermissionSnapshot> = _permissionSnapshot.asStateFlow()

  init {
    viewModelScope.launch {
      settingsRepository.settingsFlow.collect { loaded ->
        AnalyzerStateHolder.updateSettings(loaded)
      }
    }
    refreshPermissions()
    if (latestResult.value == null) {
      runSampleScenario(SampleScenarioType.BULLISH_SUPPORT_BOUNCE, triggerAlert = false)
    }
  }

  fun refreshPermissions() {
    val overlayOk = Settings.canDrawOverlays(appContext)
    val notifOk =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
          appContext,
          android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
      } else {
        true
      }
    _permissionSnapshot.value = PermissionSnapshot(overlayOk, notifOk)
  }

  /**
   * Uses Google ML Kit TextRecognition directly on a projected or captured chart Bitmap
   * to extract active asset/pair name, current price, price scale ticks, and timeframe.
   */
  suspend fun extractAssetAndPriceWithMlKit(
    bitmap: Bitmap,
    lastKnownPair: String? = latestResult.value?.pairName,
    lastKnownPrice: Double? = latestResult.value?.currentPrice,
  ): OcrFrameReading {
    val elements =
      withTimeoutOrNull(1800L) {
        suspendCancellableCoroutine { cont ->
          try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            textRecognizer
              .process(inputImage)
              .addOnSuccessListener { visionText ->
                val extracted = mutableListOf<OcrTextElement>()
                for (block in visionText.textBlocks) {
                  extracted.add(OcrTextElement(block.text, block.boundingBox))
                  for (line in block.lines) {
                    extracted.add(OcrTextElement(line.text, line.boundingBox))
                  }
                }
                if (cont.isActive) cont.resume(extracted)
              }
              .addOnFailureListener {
                if (cont.isActive) cont.resume(emptyList())
              }
          } catch (_: Throwable) {
            if (cont.isActive) cont.resume(emptyList())
          }
        }
      } ?: emptyList()

    return ocrParser
      .parseElements(
        elements = elements,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        lastKnownPair = lastKnownPair,
        lastKnownPrice = lastKnownPrice,
      )
      .also { _latestOcrReading.value = it }
  }

  /**
   * Processes a projected frame Bitmap through ML Kit TextRecognition,
   * CandlestickVisionExtractor, and SignalEngine (EMA 9/21, Bollinger Bands, S/R).
   */
  fun processProjectedFrame(
    bitmap: Bitmap,
    mode: AnalyzerMode = AnalyzerMode.LIVE_SCREEN_SCAN,
    triggerAlert: Boolean = true,
  ) {
    viewModelScope.launch {
      _isAnalyzingFrame.value = true
      try {
        val result =
          withContext(Dispatchers.Default) {
            val ocrReading = extractAssetAndPriceWithMlKit(bitmap)
            val vision =
              visionExtractor.extractCandles(
                bitmap = bitmap,
                scalePoints = ocrReading.scalePoints,
                fallbackAnchorPrice = ocrReading.currentPrice,
              )

            if (vision.candles.size >= 12) {
              signalEngine.evaluateFrame(
                candles = vision.candles,
                ocrReading = ocrReading,
                mode = if (ocrReading.usedFallback) AnalyzerMode.OCR_FALLBACK else mode,
                priceIsNormalizedFallback = vision.priceIsNormalizedFallback,
              ).copy(previewBitmap = bitmap)
            } else {
              pipeline.analyzeCapturedBitmap(bitmap)
            }
          }

        val dispatch =
          if (triggerAlert) {
            notificationManager.maybeNotifySignal(result, settings.value)
          } else {
            NotificationDispatchResult(notificationSent = false, suppressedByCooldown = false)
          }

        AnalyzerStateHolder.recordResult(
          result = result,
          notificationSent = dispatch.notificationSent,
          suppressedByCooldown = dispatch.suppressedByCooldown,
          incrementFrameCount = mode == AnalyzerMode.LIVE_SCREEN_SCAN,
        )
      } finally {
        _isAnalyzingFrame.value = false
      }
    }
  }

  fun startLiveScreenScan(resultCode: Int, data: Intent) {
    val intent = Intent(appContext, ScreenAnalyzerService::class.java)
    intent.action = ScreenAnalyzerService.ACTION_START_SCAN
    intent.putExtra(ScreenAnalyzerService.EXTRA_RESULT_CODE, resultCode)
    intent.putExtra(ScreenAnalyzerService.EXTRA_RESULT_DATA, data)
    ContextCompat.startForegroundService(appContext, intent)
  }

  fun stopLiveScreenScan() {
    val intent = Intent(appContext, ScreenAnalyzerService::class.java)
    intent.action = ScreenAnalyzerService.ACTION_STOP_SCAN
    appContext.startService(intent)
  }

  fun toggleFloatingHud() {
    refreshPermissions()
    if (!Settings.canDrawOverlays(appContext)) return

    val intent = Intent(appContext, ScreenAnalyzerService::class.java).apply {
      action = ScreenAnalyzerService.ACTION_TOGGLE_HUD
    }
    try {
      if (scanStatus.value.isScanning) {
        appContext.startService(intent)
      } else {
        ContextCompat.startForegroundService(appContext, intent)
      }
    } catch (_: Throwable) {
      runCatching { appContext.startService(intent) }
    }
  }

  fun runSampleScenario(scenario: SampleScenarioType, triggerAlert: Boolean = true) {
    viewModelScope.launch {
      _isAnalyzingFrame.value = true
      try {
        val result =
          withContext(Dispatchers.Default) {
            pipeline.analyzeSampleScenario(scenario)
          }
        val dispatch =
          if (triggerAlert) {
            notificationManager.maybeNotifySignal(result, settings.value)
          } else {
            NotificationDispatchResult(notificationSent = false, suppressedByCooldown = false)
          }
        AnalyzerStateHolder.recordResult(
          result = result,
          notificationSent = dispatch.notificationSent,
          suppressedByCooldown = dispatch.suppressedByCooldown,
          incrementFrameCount = false,
        )
      } finally {
        _isAnalyzingFrame.value = false
      }
    }
  }

  fun analyzeCapturedImageUri(uri: Uri) {
    viewModelScope.launch {
      _isAnalyzingFrame.value = true
      try {
        val bitmap = withContext(Dispatchers.IO) { decodeBitmapFromUri(uri) }
        if (bitmap != null) {
          val ocr = extractAssetAndPriceWithMlKit(bitmap, lastKnownPair = null, lastKnownPrice = null)
          _latestOcrReading.value = ocr
          val result = withContext(Dispatchers.Default) { pipeline.analyzeCapturedBitmap(bitmap) }
          val dispatch = notificationManager.maybeNotifySignal(result, settings.value)
          AnalyzerStateHolder.recordResult(
            result = result,
            notificationSent = dispatch.notificationSent,
            suppressedByCooldown = dispatch.suppressedByCooldown,
            incrementFrameCount = false,
          )
        }
      } finally {
        _isAnalyzingFrame.value = false
      }
    }
  }

  fun clearHistory() {
    AnalyzerStateHolder.clearHistory()
  }

  fun setScanIntervalMs(intervalMs: Long) {
    viewModelScope.launch { settingsRepository.updateScanInterval(intervalMs) }
  }

  fun setAlertCooldownSeconds(seconds: Int) {
    viewModelScope.launch { settingsRepository.updateCooldownSeconds(seconds) }
  }

  fun setHudCompactMode(compact: Boolean) {
    viewModelScope.launch { settingsRepository.updateHudCompactMode(compact) }
  }

  fun setHudEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateHudEnabled(enabled) }
  }

  fun setNotificationsEnabled(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateNotificationsEnabled(enabled) }
  }

  fun setThemePreference(theme: ThemePreference) {
    viewModelScope.launch { settingsRepository.updateThemePreference(theme) }
  }

  private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(appContext.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = true
        }
      } else {
        @Suppress("DEPRECATION")
        MediaStore.Images.Media.getBitmap(appContext.contentResolver, uri)
      }
    } catch (_: Throwable) {
      runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream)
        }
      }.getOrNull()
    }
  }

  override fun onCleared() {
    runCatching { textRecognizer.close() }
    super.onCleared()
  }
}
