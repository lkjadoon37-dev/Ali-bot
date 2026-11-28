package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AnalyzerSettings
import com.example.model.ThemePreference
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.analyzerDataStore: DataStore<Preferences> by
  preferencesDataStore(name = "quotex_analyzer_prefs")

class SettingsRepository(private val context: Context) {

  private object Keys {
    val SCAN_INTERVAL_MS = longPreferencesKey("scan_interval_ms")
    val COOLDOWN_SECONDS = intPreferencesKey("cooldown_seconds")
    val HUD_COMPACT_MODE = booleanPreferencesKey("hud_compact_mode")
    val HUD_ENABLED = booleanPreferencesKey("hud_enabled")
    val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    val LATE_WINDOW_20S_TO_5S_ENABLED = booleanPreferencesKey("late_window_20s_to_5s_enabled")
    val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
  }

  val settingsFlow: Flow<AnalyzerSettings> =
    context.analyzerDataStore.data
      .catch { exception ->
        if (exception is IOException) {
          emit(emptyPreferences())
        } else {
          throw exception
        }
      }
      .map { prefs ->
        val themeName = prefs[Keys.THEME_PREFERENCE] ?: ThemePreference.DARK.name
        val theme =
          runCatching { ThemePreference.valueOf(themeName) }.getOrDefault(ThemePreference.DARK)
        AnalyzerSettings(
          scanIntervalMs = prefs[Keys.SCAN_INTERVAL_MS] ?: 1200L,
          alertCooldownSeconds = prefs[Keys.COOLDOWN_SECONDS] ?: 60,
          hudCompactMode = prefs[Keys.HUD_COMPACT_MODE] ?: false,
          hudEnabled = prefs[Keys.HUD_ENABLED] ?: true,
          notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
          lateWindow20sTo5sEnabled = prefs[Keys.LATE_WINDOW_20S_TO_5S_ENABLED] ?: false,
          themePreference = theme,
        )
      }

  suspend fun saveAllSettings(settings: AnalyzerSettings) {
    context.analyzerDataStore.edit { prefs ->
      prefs[Keys.SCAN_INTERVAL_MS] = settings.scanIntervalMs.coerceIn(600L, 4000L)
      prefs[Keys.COOLDOWN_SECONDS] = settings.alertCooldownSeconds.coerceIn(15, 300)
      prefs[Keys.HUD_COMPACT_MODE] = settings.hudCompactMode
      prefs[Keys.HUD_ENABLED] = settings.hudEnabled
      prefs[Keys.NOTIFICATIONS_ENABLED] = settings.notificationsEnabled
      prefs[Keys.LATE_WINDOW_20S_TO_5S_ENABLED] = settings.lateWindow20sTo5sEnabled
      prefs[Keys.THEME_PREFERENCE] = settings.themePreference.name
    }
  }

  suspend fun updateScanInterval(intervalMs: Long) {
    context.analyzerDataStore.edit {
      it[Keys.SCAN_INTERVAL_MS] = intervalMs.coerceIn(600L, 4000L)
    }
  }

  suspend fun updateCooldownSeconds(seconds: Int) {
    context.analyzerDataStore.edit { it[Keys.COOLDOWN_SECONDS] = seconds.coerceIn(15, 300) }
  }

  suspend fun updateHudCompactMode(compact: Boolean) {
    context.analyzerDataStore.edit { it[Keys.HUD_COMPACT_MODE] = compact }
  }

  suspend fun updateHudEnabled(enabled: Boolean) {
    context.analyzerDataStore.edit { it[Keys.HUD_ENABLED] = enabled }
  }

  suspend fun updateNotificationsEnabled(enabled: Boolean) {
    context.analyzerDataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
  }

  suspend fun updateLateWindow20sTo5sEnabled(enabled: Boolean) {
    context.analyzerDataStore.edit { it[Keys.LATE_WINDOW_20S_TO_5S_ENABLED] = enabled }
  }

  suspend fun updateThemePreference(theme: ThemePreference) {
    context.analyzerDataStore.edit { it[Keys.THEME_PREFERENCE] = theme.name }
  }
}
