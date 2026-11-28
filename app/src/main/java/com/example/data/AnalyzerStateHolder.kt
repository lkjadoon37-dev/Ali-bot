package com.example.data

import com.example.model.AnalyzerSettings
import com.example.model.ScanStatus
import com.example.model.SignalAnalysisResult
import com.example.model.SignalLogEntry
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object AnalyzerStateHolder {

  private val idCounter = AtomicLong(1L)

  private val _latestResult = MutableStateFlow<SignalAnalysisResult?>(null)
  val latestResult: StateFlow<SignalAnalysisResult?> = _latestResult.asStateFlow()

  private val _signalHistory = MutableStateFlow<List<SignalLogEntry>>(emptyList())
  val signalHistory: StateFlow<List<SignalLogEntry>> = _signalHistory.asStateFlow()

  private val _scanStatus = MutableStateFlow(ScanStatus())
  val scanStatus: StateFlow<ScanStatus> = _scanStatus.asStateFlow()

  private val _settings = MutableStateFlow(AnalyzerSettings())
  val settings: StateFlow<AnalyzerSettings> = _settings.asStateFlow()

  private val _lastKnownPair = MutableStateFlow<String?>(null)
  val lastKnownPair: StateFlow<String?> = _lastKnownPair.asStateFlow()

  private val _lastKnownPrice = MutableStateFlow<Double?>(null)
  val lastKnownPrice: StateFlow<Double?> = _lastKnownPrice.asStateFlow()

  @Volatile private var onSettingsChanged: ((AnalyzerSettings) -> Unit)? = null

  fun attachSettingsListener(listener: ((AnalyzerSettings) -> Unit)?) {
    onSettingsChanged = listener
  }

  fun updateSettings(newSettings: AnalyzerSettings) {
    _settings.value = newSettings
    onSettingsChanged?.invoke(newSettings)
  }

  fun updateScanStatus(transform: (ScanStatus) -> ScanStatus) {
    _scanStatus.update(transform)
  }

  fun recordResult(
    result: SignalAnalysisResult,
    notificationSent: Boolean,
    suppressedByCooldown: Boolean,
    incrementFrameCount: Boolean = false,
  ) {
    val cleanPair = result.pairName.takeIf {
      it.isNotBlank() && !it.contains("Fallback", true) && !it.contains("N/A", true)
    }
    if (cleanPair != null) {
      _lastKnownPair.value = cleanPair
    }

    val cleanPrice = result.currentPrice.takeIf { it.isFinite() && it > 0.0 }
    if (cleanPrice != null) {
      _lastKnownPrice.value = cleanPrice
    }

    val preservedResult =
      if (cleanPair == null && _lastKnownPair.value != null) {
        result.copy(pairName = _lastKnownPair.value!!)
      } else {
        result
      }

    _latestResult.value = preservedResult

    val entry =
      SignalLogEntry(
        id = idCounter.getAndIncrement(),
        timestampMs = preservedResult.timestampMs,
        pairName = preservedResult.pairName,
        price = preservedResult.currentPrice,
        timeframe = preservedResult.timeframeLabel,
        signal = preservedResult.signal,
        confidencePercent = preservedResult.confidencePercent,
        trend = preservedResult.trend,
        summary = preservedResult.decisionSummary,
        notificationSent = notificationSent,
        suppressedByCooldown = suppressedByCooldown,
      )
    _signalHistory.update { existing ->
      (listOf(entry) + existing).take(100)
    }
    _scanStatus.update { current ->
      current.copy(
        framesProcessed = if (incrementFrameCount) current.framesProcessed + 1 else current.framesProcessed,
        lastScanTimestampMs = preservedResult.timestampMs,
        lastNotificationTimestampMs =
          if (notificationSent) preservedResult.timestampMs else current.lastNotificationTimestampMs,
        statusMessage =
          "${preservedResult.mode.label}: ${preservedResult.pairName} • ${preservedResult.signal.label} (${preservedResult.confidencePercent}%)",
      )
    }
  }

  fun clearHistory() {
    _signalHistory.value = emptyList()
  }
}
