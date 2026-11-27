package com.example.service

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.analysis.PriceActionAnalyzer
import com.example.data.AnalyzerStateHolder
import com.example.model.AnalyzerSettings
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult
import com.example.model.TrendDirection
import com.example.model.WickRejection
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.PlusJakartaSansFontFamily
import com.example.ui.theme.SpaceGroteskFontFamily

class FloatingHudController(
  private val context: Context,
  private val onRequestStopScan: () -> Unit,
) {
  private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
  private var overlayView: ComposeView? = null
  private var lifecycleOwner: OverlayLifecycleOwner? = null
  private var layoutParams: WindowManager.LayoutParams? = null

  fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(context)

  fun show(): Boolean {
    if (!canDrawOverlay()) return false
    if (overlayView != null) return true

    val type =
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
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
          WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
      ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 24
        y = 140
      }

    val owner = OverlayLifecycleOwner()
    owner.onCreate()
    owner.onStart()
    owner.onResume()

    val composeView =
      ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent {
          FloatingHudContent(
            onClose = { hide() },
            onStopScan = { onRequestStopScan() },
          )
        }

        // Smooth drag handling across screen
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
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
                params.x = initialX + dx
                params.y = initialY + dy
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

    return try {
      windowManager.addView(composeView, params)
      overlayView = composeView
      lifecycleOwner = owner
      layoutParams = params
      AnalyzerStateHolder.updateScanStatus { it.copy(isHudVisible = true) }
      true
    } catch (_: Throwable) {
      owner.onDestroy()
      false
    }
  }

  fun hide() {
    overlayView?.let { view ->
      runCatching { windowManager.removeView(view) }
    }
    lifecycleOwner?.onDestroy()
    overlayView = null
    lifecycleOwner = null
    layoutParams = null
    AnalyzerStateHolder.updateScanStatus { it.copy(isHudVisible = false) }
  }

  fun isShowing(): Boolean = overlayView != null
}

private class OverlayLifecycleOwner :
  LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
  private val lifecycleRegistry = LifecycleRegistry(this)
  private val store = ViewModelStore()
  private val savedStateController = SavedStateRegistryController.create(this)

  override val lifecycle: Lifecycle get() = lifecycleRegistry
  override val viewModelStore: ViewModelStore get() = store
  override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

  fun onCreate() {
    savedStateController.performRestore(null)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
  }

  fun onStart() {
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
  }

  fun onResume() {
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
  }

  fun onDestroy() {
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    store.clear()
  }
}

@Composable
private fun FloatingHudContent(
  onClose: () -> Unit,
  onStopScan: () -> Unit,
) {
  val latestResult by AnalyzerStateHolder.latestResult.collectAsState()
  val settings by AnalyzerStateHolder.settings.collectAsState()
  val scanStatus by AnalyzerStateHolder.scanStatus.collectAsState()
  var expanded by remember(settings.hudCompactMode) { mutableStateOf(!settings.hudCompactMode) }
  val lateWindowEnabled = settings.lateWindow20sTo5sEnabled

  val bg = Color(0xEC0C111C)
  val border = Color(0xFF28354C)
  val signalColor =
    when (latestResult?.signal) {
      SignalAction.CALL -> Color(0xFF00E676)
      SignalAction.PUT -> Color(0xFFFF3D57)
      else -> Color(0xFFFFB300)
    }

  Column(
    modifier =
      Modifier.widthIn(min = 248.dp, max = 308.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(bg)
        .border(1.2.dp, signalColor.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
        .padding(10.dp)
  ) {
    // Top Header Bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Default.DragIndicator,
          contentDescription = "Drag HUD",
          tint = Color(0xFF7D8FA8),
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(4.dp))
        Box(
          modifier =
            Modifier.size(8.dp)
              .clip(CircleShape)
              .background(if (scanStatus.isScanning) Color(0xFF00E676) else Color(0xFFFFB300))
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = latestResult?.pairName ?: "QUOTEX M1",
          color = Color.White,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        // Dedicated 20s-5s Buyer/Seller tab pill
        val pillColor = if (lateWindowEnabled) Color(0xFF38BDF8) else Color(0xFF7D8FA8)
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(6.dp))
              .background(pillColor.copy(alpha = if (lateWindowEnabled) 0.22f else 0.10f))
              .border(1.dp, pillColor.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
              .clickable {
                AnalyzerStateHolder.updateSettings { current: AnalyzerSettings ->
                  current.copy(lateWindow20sTo5sEnabled = !current.lateWindow20sTo5sEnabled)
                }
              }
              .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = if (lateWindowEnabled) "20s-5s ON" else "20s-5s",
            color = pillColor,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 9.sp,
          )
        }
        Spacer(Modifier.width(6.dp))
        Icon(
          imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = "Toggle HUD details",
          tint = Color(0xFFA9B7CC),
          modifier = Modifier.size(20.dp).clickable { expanded = !expanded },
        )
        Spacer(Modifier.width(6.dp))
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Hide HUD",
          tint = Color(0xFFA9B7CC),
          modifier = Modifier.size(18.dp).clickable { onClose() },
        )
      }
    }

    Spacer(Modifier.height(8.dp))

    // Signal Badge + Confidence + Price Row
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      val signalLabel = latestResult?.signal?.label ?: "WAIT"
      val confidence = latestResult?.confidencePercent ?: 0
      Box(
        modifier =
          Modifier.clip(RoundedCornerShape(8.dp))
            .background(signalColor.copy(alpha = 0.18f))
            .border(1.dp, signalColor, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "$signalLabel  $confidence%",
          color = signalColor,
          fontFamily = SpaceGroteskFontFamily,
          fontWeight = FontWeight.Bold,
          fontSize = 13.sp,
        )
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = latestResult?.let { formatHudPrice(it) } ?: "Scanning...",
          color = Color.White,
          fontFamily = JetBrainsMonoFontFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 13.sp,
        )
        val tf = latestResult?.timeframeLabel ?: "M1"
        val cd = latestResult?.candleCountdown?.let { " • $it" } ?: ""
        Text(
          text = "$tf$cd",
          color = Color(0xFF38BDF8),
          fontFamily = JetBrainsMonoFontFamily,
          fontSize = 10.sp,
        )
      }
    }

    if (expanded) {
      Spacer(Modifier.height(8.dp))
      Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(border))
      Spacer(Modifier.height(8.dp))

      val trend = latestResult?.trend ?: TrendDirection.SIDEWAYS
      val trendColor =
        when (trend) {
          TrendDirection.BULLISH -> Color(0xFF00E676)
          TrendDirection.BEARISH -> Color(0xFFFF3D57)
          TrendDirection.SIDEWAYS -> Color(0xFFFFB300)
        }

      HudRow(label = "Trend", value = trend.label, valueColor = trendColor)
      HudRow(
        label = "Wick",
        value =
          when {
            latestResult?.wickRejection?.hasBullishLowerWick == true -> "Lower Rejection ✓"
            latestResult?.wickRejection?.hasBearishUpperWick == true -> "Upper Rejection ✓"
            else -> "No S/R Rejection"
          },
        valueColor = Color(0xFFD5DFEE),
      )

      if (lateWindowEnabled) {
        val power =
          latestResult?.let { res ->
            PriceActionAnalyzer.assessBuyerSellerPower(
              candles = res.candles,
              wickRejection =
                res.wickRejection
                  ?: WickRejection(
                    hasBullishLowerWick = false,
                    hasBearishUpperWick = false,
                    lowerWickRatio = 0.0,
                    upperWickRatio = 0.0,
                    nearSupportZone = null,
                    nearResistanceZone = null,
                    statusSummary = "",
                  ),
              countdownText = res.candleCountdown,
              lateWindowToggleEnabled = true,
            )
          }
        val powerText =
          power?.let {
            if (it.isLateWindowActive) {
              "B ${it.buyerPowerPercent}% / S ${it.sellerPowerPercent}% (20s-5s)"
            } else {
              "B ${it.buyerPowerPercent}% / S ${it.sellerPowerPercent}% (Armed)"
            }
          } ?: "Armed (20s-5s)"

        HudRow(
          label = "20s-5s Tab",
          value = powerText,
          valueColor = if (power?.isLateWindowActive == true) Color(0xFF38BDF8) else Color(0xFFA9B7CC),
        )
      }

      val dec = if ((latestResult?.currentPrice ?: 0.0) > 50.0) 3 else 5
      val immRes =
        latestResult?.srSummary?.immediateResistance?.let { String.format("%.${dec}f", it.price) } ?: "—"
      val strRes =
        latestResult?.srSummary?.strongResistance?.let { String.format("%.${dec}f", it.price) } ?: "—"
      val immSup =
        latestResult?.srSummary?.immediateSupport?.let { String.format("%.${dec}f", it.price) } ?: "—"
      val strSup =
        latestResult?.srSummary?.strongSupport?.let { String.format("%.${dec}f", it.price) } ?: "—"

      HudRow(label = "Imm / Str Res", value = "$immRes / $strRes", valueColor = Color(0xFFFF7A8A))
      HudRow(label = "Imm / Str Sup", value = "$immSup / $strSup", valueColor = Color(0xFF5EEAD4))

      Spacer(Modifier.height(6.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = if (latestResult?.priceIsNormalizedFallback == true) "Fallback scale" else "Live OCR + TA",
          color = Color(0xFF7D8FA8),
          fontFamily = PlusJakartaSansFontFamily,
          fontSize = 10.sp,
        )
        Text(
          text = if (scanStatus.isScanning) "Stop Scan" else "Idle",
          color = Color(0xFFFF6B81),
          fontFamily = PlusJakartaSansFontFamily,
          fontWeight = FontWeight.SemiBold,
          fontSize = 11.sp,
          modifier = Modifier.clickable { if (scanStatus.isScanning) onStopScan() },
        )
      }
    }
  }
}

@Composable
private fun HudRow(label: String, value: String, valueColor: Color) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      color = Color(0xFF8CA0BA),
      fontFamily = PlusJakartaSansFontFamily,
      fontSize = 11.sp,
    )
    Text(
      text = value,
      color = valueColor,
      fontFamily = JetBrainsMonoFontFamily,
      fontWeight = FontWeight.Medium,
      fontSize = 11.sp,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private fun formatHudPrice(result: SignalAnalysisResult): String {
  val dec = if (result.currentPrice > 50.0) 3 else 5
  return String.format("%.${dec}f", result.currentPrice)
}
