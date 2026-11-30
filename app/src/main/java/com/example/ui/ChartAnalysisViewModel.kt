
package com.example.ui

import android.Manifest
import android.app.AppOpsManager
import android.app.Activity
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
import com.example.data.AnalyzerStateHolder
import com.example.data.SettingsRepository
import com.example.model.AnalyzerSettings
import com.example.model.SampleScenarioType
import com.example.model.ScanStatus
import com.example.model.SignalAnalysisResult
import com.example.model.SignalLogEntry
import com.example.model.ThemePreference
import com.example.service.ScreenAnalyzerService
import com.example.service.SignalNotificationManager
import com.example.vision.FrameAnalysisPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PermissionSnapshot(
    val overlayGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val usageAccessGranted: Boolean = false,
)

class ChartAnalysisViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsRepository = SettingsRepository(appContext)
    private val pipeline = FrameAnalysisPipeline()
    private val notificationManager = SignalNotificationManager(appContext)

    val latestResult: StateFlow<SignalAnalysisResult?> =
        AnalyzerStateHolder.latestResult

    val signalHistory: StateFlow<List<SignalLogEntry>> =
        AnalyzerStateHolder.signalHistory

    val scanStatus: StateFlow<ScanStatus> =
        AnalyzerStateHolder.scanStatus

    val settings: StateFlow<AnalyzerSettings> =
        AnalyzerStateHolder.settings

    private val _permissionSnapshot = MutableStateFlow(PermissionSnapshot())
    val permissionSnapshot: StateFlow<PermissionSnapshot> =
        _permissionSnapshot.asStateFlow()

    private val _isAnalyzingFrame = MutableStateFlow(false)
    val isAnalyzingFrame: StateFlow<Boolean> =
        _isAnalyzingFrame.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settingsFlow.collect { loaded ->
                AnalyzerStateHolder.updateSettings(loaded)
            }
        }
        refreshPermissions()
    }

    fun refreshPermissions() {
        val notificationsGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        _permissionSnapshot.value = PermissionSnapshot(
            overlayGranted = Settings.canDrawOverlays(appContext),
            notificationsGranted = notificationsGranted,
            usageAccessGranted = hasUsageAccess(),
        )
    }

    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = appContext.getSystemService(android.content.Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    appContext.packageName,
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    appContext.packageName,
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun startLiveScreenScan(resultCode: Int, resultData: Intent) {
        if (resultCode != Activity.RESULT_OK) return

        val intent = Intent(appContext, ScreenAnalyzerService::class.java).apply {
            action = ScreenAnalyzerService.ACTION_START_SCAN
            putExtra(ScreenAnalyzerService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenAnalyzerService.EXTRA_RESULT_DATA, resultData)
        }

        try {
            ContextCompat.startForegroundService(appContext, intent)
            AnalyzerStateHolder.updateScanStatus {
                it.copy(
                    isScanning = true,
                    statusMessage = "Live screen capture starting…",
                )
            }
        } catch (error: Exception) {
            AnalyzerStateHolder.updateScanStatus {
                it.copy(
                    isScanning = false,
                    statusMessage = "Could not start screen capture: ${error.message ?: "unknown error"}",
                )
            }
        }
    }

    fun stopLiveScreenScan() {
        appContext.startService(
            Intent(appContext, ScreenAnalyzerService::class.java).apply {
                action = ScreenAnalyzerService.ACTION_STOP_SCAN
            },
        )

        AnalyzerStateHolder.updateScanStatus {
            it.copy(
                isScanning = false,
                isHudVisible = false,
                statusMessage = "Live screen scan stopped",
            )
        }
    }

    fun toggleFloatingHud() {
        appContext.startService(
            Intent(appContext, ScreenAnalyzerService::class.java).apply {
                action = ScreenAnalyzerService.ACTION_TOGGLE_HUD
            },
        )

        AnalyzerStateHolder.updateScanStatus {
            it.copy(isHudVisible = !it.isHudVisible)
        }
    }

    fun analyzeCapturedImageUri(uri: Uri) {
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                decodeBitmap(uri)
            }

            if (bitmap == null) {
                AnalyzerStateHolder.updateScanStatus {
                    it.copy(statusMessage = "Could not open selected image")
                }
                return@launch
            }

            analyzeBitmap(bitmap, recycleAfter = true)
        }
    }

    fun runSampleScenario(scenario: SampleScenarioType) {
        viewModelScope.launch {
            if (_isAnalyzingFrame.value) return@launch

            _isAnalyzingFrame.value = true

            try {
                val result = withContext(Dispatchers.Default) {
                    pipeline.analyzeSampleScenario(scenario)
                }
                publishResult(result)
            } catch (error: Exception) {
                AnalyzerStateHolder.updateScanStatus {
                    it.copy(
                        statusMessage = "Sample analysis failed: ${error.message ?: "unknown error"}",
                    )
                }
            } finally {
                _isAnalyzingFrame.value = false
            }
        }
    }

    private suspend fun analyzeBitmap(bitmap: Bitmap, recycleAfter: Boolean) {
        if (_isAnalyzingFrame.value) {
            if (recycleAfter && !bitmap.isRecycled) bitmap.recycle()
            return
        }

        _isAnalyzingFrame.value = true

        try {
            val result = withContext(Dispatchers.Default) {
                pipeline.analyzeCapturedBitmap(bitmap)
            }

            // Keep a separate preview copy because the source bitmap
            // is recycled in finally below.
            val previewCopy = runCatching {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }.getOrNull()

            publishResult(
                result.copy(previewBitmap = previewCopy)
            )
        } catch (error: Exception) {
            AnalyzerStateHolder.updateScanStatus {
                it.copy(
                    statusMessage = "Image analysis failed: ${error.message ?: "unknown error"}",
                )
            }
        } finally {
            _isAnalyzingFrame.value = false
            if (recycleAfter && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun publishResult(result: SignalAnalysisResult) {
        val dispatch = notificationManager.maybeNotifySignal(
            result,
            settings.value,
        )

        AnalyzerStateHolder.recordResult(
            result = result,
            notificationSent = dispatch.notificationSent,
            suppressedByCooldown = dispatch.suppressedByCooldown,
        )
    }

    private fun decodeBitmap(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(
                    appContext.contentResolver,
                    uri,
                )
                ImageDecoder.decodeBitmap(source)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(
                    appContext.contentResolver,
                    uri,
                )
            }
        } catch (_: Exception) {
            try {
                appContext.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun updateSettings(
        transform: (AnalyzerSettings) -> AnalyzerSettings,
    ) {
        val updated = transform(settings.value)
        AnalyzerStateHolder.updateSettings(updated)

        viewModelScope.launch {
            runCatching {
                settingsRepository.saveAllSettings(updated)
            }
        }
    }

    fun setScanIntervalMs(value: Long) {
        updateSettings {
            it.copy(scanIntervalMs = value.coerceIn(600L, 4000L))
        }
    }

    fun setAlertCooldownSeconds(value: Int) {
        updateSettings {
            it.copy(alertCooldownSeconds = value.coerceIn(15, 300))
        }
    }

    fun setHudEnabled(enabled: Boolean) {
        updateSettings {
            it.copy(hudEnabled = enabled)
        }
    }

    fun setHudCompactMode(compact: Boolean) {
        updateSettings {
            it.copy(hudCompactMode = compact)
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        updateSettings {
            it.copy(notificationsEnabled = enabled)
        }
    }

    fun setThemePreference(theme: ThemePreference) {
        updateSettings {
            it.copy(themePreference = theme)
        }
    }

    fun setLateWindow20sTo5sEnabled(enabled: Boolean) {
        updateSettings {
            it.copy(lateWindow20sTo5sEnabled = enabled)
        }
    }

    fun clearHistory() {
        AnalyzerStateHolder.clearHistory()
    }
}
