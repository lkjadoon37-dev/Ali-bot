package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.service.ScreenAnalyzerService
import com.example.ui.screens.FrameLabScreen
import com.example.ui.screens.LiveDashboardScreen
import com.example.ui.screens.SetupAndSettingsScreen
import com.example.ui.screens.SignalsHistoryScreen
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors

enum class AppDestination(
  val route: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  Monitor("monitor", R.string.nav_monitor, Icons.Filled.Analytics, Icons.Outlined.Analytics),
  FrameLab("frame_lab", R.string.nav_frame_lab, Icons.Filled.Science, Icons.Outlined.Science),
  Signals("signals", R.string.nav_signals, Icons.Filled.History, Icons.Outlined.History),
  Setup("setup", R.string.nav_setup, Icons.Filled.Settings, Icons.Outlined.Settings),
}

@Composable
fun QuotexAnalyzerApp(
  viewModel: ChartAnalysisViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val navController = rememberNavController()

  val latestResult by viewModel.latestResult.collectAsStateWithLifecycle()
  val signalHistory by viewModel.signalHistory.collectAsStateWithLifecycle()
  val scanStatus by viewModel.scanStatus.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val permissions by viewModel.permissionSnapshot.collectAsStateWithLifecycle()
  val isAnalyzing by viewModel.isAnalyzingFrame.collectAsStateWithLifecycle()

  // اپنی analyzer app میں واپس آنے پر permissions ریفریش کریں اور HUD چھپائیں
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        runCatching { viewModel.refreshPermissions() }
        runCatching {
          if (scanStatus.isScanning) {
            context.startService(
              Intent(context, ScreenAnalyzerService::class.java).apply {
                action = ScreenAnalyzerService.ACTION_HIDE_HUD
              }
            )
          }
        }
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val mediaProjectionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
      val data = result.data
      if (result.resultCode == Activity.RESULT_OK && data != null) {
        viewModel.startLiveScreenScan(result.resultCode, data)
      }
    }

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission()
    ) {
      viewModel.refreshPermissions()
    }

  val overlaySettingsLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.StartActivityForResult()
    ) {
      viewModel.refreshPermissions()
    }

  val photoPickerLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
      uri?.let { viewModel.analyzeCapturedImageUri(it) }
    }

  fun launchMediaProjectionPrompt() {
    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
  }

  fun launchOverlaySettings() {
    val intent =
      Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
      )
    overlaySettingsLauncher.launch(intent)
  }

  fun launchNotificationPermission() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: AppDestination.Monitor.route

  fun navigateTo(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  fun handleToggleHudFromMonitor() {
    viewModel.refreshPermissions()
    if (Settings.canDrawOverlays(context)) {
      viewModel.toggleFloatingHud()
    } else {
      navigateTo(AppDestination.Setup.route)
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val isExpandedWidth = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.navigationBars,
      topBar = {
        TerminalTopBar(
          isScanning = scanStatus.isScanning,
          confidenceThreshold = 70,
          modifier = Modifier.statusBarsPadding(),
        )
      },
      bottomBar = {
        if (!isExpandedWidth) {
          NavigationBar {
            AppDestination.entries.forEach { dest ->
              val selected = currentRoute == dest.route
              val label = stringResource(dest.labelRes)
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = label,
                  )
                },
                label = { Text(label) },
                modifier = Modifier.testTag("nav_${dest.route}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (isExpandedWidth) {
          NavigationRail(modifier = Modifier.fillMaxHeight()) {
            AppDestination.entries.forEach { dest ->
              val selected = currentRoute == dest.route
              val label = stringResource(dest.labelRes)
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = label,
                  )
                },
                label = { Text(label) },
                modifier = Modifier.testTag("rail_${dest.route}"),
              )
            }
          }
        }

        Box(
          modifier = Modifier.weight(1f).fillMaxHeight(),
          contentAlignment = Alignment.TopCenter,
        ) {
          NavHost(
            navController = navController,
            startDestination = AppDestination.Monitor.route,
            modifier = Modifier.fillMaxSize().widthIn(max = 920.dp),
          ) {
            composable(AppDestination.Monitor.route) {
              LiveDashboardScreen(
                latestResult = latestResult,
                scanStatus = scanStatus,
                permissions = permissions,
                onStartLiveScan = { launchMediaProjectionPrompt() },
                onStopLiveScan = { viewModel.stopLiveScreenScan() },
                onToggleHud = { handleToggleHudFromMonitor() },
                onOpenSetup = { navigateTo(AppDestination.Setup.route) },
                onOpenFrameLab = { navigateTo(AppDestination.FrameLab.route) },
              )
            }

            composable(AppDestination.FrameLab.route) {
              FrameLabScreen(
                latestResult = latestResult,
                isAnalyzing = isAnalyzing,
                onPickScreenshot = {
                  photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                  )
                },
                onRunScenario = { scenario -> viewModel.runSampleScenario(scenario) },
              )
            }

            composable(AppDestination.Signals.route) {
              SignalsHistoryScreen(
                history = signalHistory,
                onClearHistory = { viewModel.clearHistory() },
              )
            }

            composable(AppDestination.Setup.route) {
              SetupAndSettingsScreen(
                permissions = permissions,
                settings = settings,
                isScanning = scanStatus.isScanning,
                onRequestScreenCapture = { launchMediaProjectionPrompt() },
                onRequestOverlayPermission = { launchOverlaySettings() },
                onRequestNotificationPermission = { launchNotificationPermission() },
                onScanIntervalChange = { viewModel.setScanIntervalMs(it) },
                onCooldownChange = { viewModel.setAlertCooldownSeconds(it) },
                onHudEnabledChange = { viewModel.setHudEnabled(it) },
                onHudCompactChange = { viewModel.setHudCompactMode(it) },
                onNotificationsEnabledChange = { viewModel.setNotificationsEnabled(it) },
                onThemeChange = { viewModel.setThemePreference(it) },
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TerminalTopBar(
  isScanning: Boolean,
  confidenceThreshold: Int,
  modifier: Modifier = Modifier,
) {
  val trading = runCatching { LocalTradingColors.current }.getOrNull()
  val callColor = trading?.callColor ?: Color(0xFF16A34A)
  val cyanAccent = trading?.cyanAccent ?: Color(0xFF06B6D4)
  val badgeColor = if (isScanning) callColor else cyanAccent

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.surface)
        .padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column {
      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "M1 Screen OCR • EMA 9/21 • BB • S/R Engine",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Row(
      modifier =
        Modifier.clip(CircleShape)
          .background(badgeColor.copy(alpha = 0.14f))
          .padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier.size(7.dp)
            .clip(CircleShape)
            .background(badgeColor)
      )
      Spacer(Modifier.width(6.dp))
      Text(
        text = if (isScanning) "LIVE" else "MIN >$confidenceThreshold%",
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelSmall,
        color = badgeColor,
      )
    }
  }
}
