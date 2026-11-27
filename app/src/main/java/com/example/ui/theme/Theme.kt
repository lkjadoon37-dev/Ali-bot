package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.model.ThemePreference

data class TradingColors(
  val callColor: Color,
  val callContainer: Color,
  val putColor: Color,
  val putContainer: Color,
  val waitColor: Color,
  val waitContainer: Color,
  val cyanAccent: Color,
  val cardBorder: Color,
  val chartBackground: Color,
)

val LocalTradingColors =
  staticCompositionLocalOf {
    TradingColors(
      callColor = SignalCallEmerald,
      callContainer = SignalCallContainer,
      putColor = SignalPutCrimson,
      putContainer = SignalPutContainer,
      waitColor = SignalWaitAmber,
      waitContainer = SignalWaitContainer,
      cyanAccent = TelemetryCyan,
      cardBorder = ObsidianBorder,
      chartBackground = Color(0xFF0E1420),
    )
  }

private val DarkColorScheme =
  darkColorScheme(
    primary = TelemetryCyan,
    onPrimary = Color(0xFF041C2C),
    primaryContainer = TelemetryCyanContainer,
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = SignalCallEmerald,
    onSecondary = Color(0xFF022C19),
    secondaryContainer = SignalCallContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = SignalWaitAmber,
    onTertiary = Color(0xFF2E1E00),
    background = ObsidianBackground,
    onBackground = TerminalTextPrimary,
    surface = ObsidianSurface,
    onSurface = TerminalTextPrimary,
    surfaceVariant = ObsidianSurfaceElevated,
    onSurfaceVariant = TerminalTextSecondary,
    surfaceContainerHigh = ObsidianSurfaceHighlight,
    outline = ObsidianBorder,
    error = SignalPutCrimson,
    errorContainer = SignalPutContainer,
  )

private val LightColorScheme =
  lightColorScheme(
    primary = LightCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = LightCallEmerald,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF065F46),
    tertiary = LightWaitAmber,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerHigh = Color(0xFFDFE7F2),
    outline = LightBorder,
    error = LightPutCrimson,
    errorContainer = Color(0xFFFFE4E6),
  )

private val AppShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
  )

@Composable
fun QuotexM1AnalyzerTheme(
  themePreference: ThemePreference = ThemePreference.DARK,
  content: @Composable () -> Unit,
) {
  val useDark =
    when (themePreference) {
      ThemePreference.DARK -> true
      ThemePreference.LIGHT -> false
      ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }

  val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
  val tradingColors =
    if (useDark) {
      TradingColors(
        callColor = SignalCallEmerald,
        callContainer = SignalCallContainer,
        putColor = SignalPutCrimson,
        putContainer = SignalPutContainer,
        waitColor = SignalWaitAmber,
        waitContainer = SignalWaitContainer,
        cyanAccent = TelemetryCyan,
        cardBorder = ObsidianBorder,
        chartBackground = Color(0xFF0C121D),
      )
    } else {
      TradingColors(
        callColor = LightCallEmerald,
        callContainer = Color(0xFFD1FAE5),
        putColor = LightPutCrimson,
        putContainer = Color(0xFFFFE4E6),
        waitColor = LightWaitAmber,
        waitContainer = Color(0xFFFEF3C7),
        cyanAccent = LightCyan,
        cardBorder = LightBorder,
        chartBackground = Color(0xFF0F172A),
      )
    }

  CompositionLocalProvider(LocalTradingColors provides tradingColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = AppTypography,
      shapes = AppShapes,
      content = content,
    )
  }
}
