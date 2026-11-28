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
    _latestResult.value = result
    val entry =
      SignalLogEntry(
        id = idCounter.getAndIncrement(),
        timestampMs = result.timestampMs,
        pairName = result.pairName,
        price = result.currentPrice,
        timeframe = result.timeframeLabel,
        signal = result.signal,
        confidencePercent = result.confidencePercent,
        trend = result.trend,
        summary = result.decisionSummary,
        notificationSent = notificationSent,
        suppressedByCooldown = suppressedByCooldown,
      )
    _signalHistory.update { existing ->
      (listOf(entry) + existing).take(100)
    }
    _scanStatus.update { current ->
      current.copy(
        framesProcessed = if (incrementFrameCount) current.framesProcessed + 1 else current.framesProcessed,
        lastScanTimestampMs = result.timestampMs,
        lastNotificationTimestampMs =
          if (notificationSent) result.timestampMs else current.lastNotificationTimestampMs,
        statusMessage =
          "${result.mode.label}: ${result.pairName} • ${result.signal.label} (${result.confidencePercent}%)",
      )
    }
  }

  fun clearHistory() {
    _signalHistory.value = emptyList()
  }
}
