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

  val latestResult: StateFlow<SignalAnalysisResult?> = AnalyzerStateHolder.
