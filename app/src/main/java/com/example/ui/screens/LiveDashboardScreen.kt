
package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.ScanStatus
import com.example.model.SignalAnalysisResult
import com.example.ui.PermissionSnapshot
import com.example.ui.components.CandlestickChartCard
import com.example.ui.components.ConfirmationCriteriaCard
import com.example.ui.components.IndependentSignalCards
import com.example.ui.components.SignalHeroCard
import com.example.ui.components.SupportResistanceCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalTradingColors

private data class SafeTradingColors(
    val callColor: Color,
    val putColor: Color,
    val waitColor: Color,
    val waitContainer: Color,
    val cyanAccent: Color,
    val cardBorder: Color,
)

@Composable
private fun rememberSafeTradingColors(): SafeTradingColors {
    val current = LocalTradingColors.current
    return SafeTradingColors(
        callColor = current.callColor,
        putColor = current.putColor,
        waitColor = current.waitColor,
        waitContainer = current.waitContainer,
        cyanAccent = current.cyanAccent,
        cardBorder = current.cardBorder,
    )
}

@Composable
fun LiveDashboardScreen(
    latestResult: SignalAnalysisResult?,
    scanStatus: ScanStatus,
    permissions: PermissionSnapshot,
    onStartLiveScan: () -> Unit,
    onStopLiveScan: () -> Unit,
    onToggleHud: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenFrameLab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val trading = rememberSafeTradingColors()

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("live_scanner_control_card"),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, trading.cardBorder),
                tonalElevation = 2.dp,
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(10.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (scanStatus.isScanning) trading.callColor
                                        else trading.waitColor
                                    )
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (scanStatus.isScanning)
                                        "Live Screen Scanner Running"
                                    else "Scanner Standby",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = scanStatus.statusMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Text(
                            text = "${scanStatus.framesProcessed} frames",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelMedium,
                            color = trading.cyanAccent,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (scanStatus.isScanning) {
                            Button(
                                onClick = onStopLiveScan,
                                modifier = Modifier.weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("stop_live_scan_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = trading.putColor,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop Screen Scan")
                                Spacer(Modifier.width(6.dp))
                                Text("Stop Scan")
                            }
                        } else {
                            Button(
                                onClick = onStartLiveScan,
                                modifier = Modifier.weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("start_live_scan_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = trading.callColor,
                                    contentColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Start Screen Scan")
                                Spacer(Modifier.width(6.dp))
                                Text("Start Live Scan")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (permissions.overlayGranted) onToggleHud()
                                else onOpenSetup()
                            },
                            modifier = Modifier.weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("toggle_hud_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, trading.cyanAccent.copy(alpha = 0.6f)),
                        ) {
                            Icon(
                                imageVector = if (permissions.overlayGranted)
                                    Icons.Default.Layers else Icons.Default.Tune,
                                contentDescription = "Floating HUD Control",
                                tint = trading.cyanAccent,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when {
                                    !permissions.overlayGranted -> "Enable HUD"
                                    scanStatus.isHudVisible -> "Hide HUD"
                                    else -> "Show HUD"
                                },
                                color = trading.cyanAccent,
                            )
                        }
                    }

                    if (!permissions.overlayGranted || !permissions.notificationsGranted || !permissions.usageAccessGranted) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(trading.waitContainer.copy(alpha = 0.55f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Overlay, app detection or Alert permission pending",
                                style = MaterialTheme.typography.bodyMedium,
                                color = trading.waitColor,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = onOpenSetup,
                                modifier = Modifier.testTag("open_permissions_setup_button"),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Configure")
                            }
                        }
                    }
                }
            }
        }

        if (latestResult != null) {
            item { SignalHeroCard(result = latestResult) }

            // Three independent engines: no combined score or cross-engine gating.
            item { IndependentSignalCards(result = latestResult) }

            item { CandlestickChartCard(result = latestResult) }
            item { SupportResistanceCard(result = latestResult) }
            item { ConfirmationCriteriaCard(result = latestResult) }
        } else {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, trading.cardBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Science,
                            contentDescription = "No frame analyzed yet",
                            tint = trading.cyanAccent,
                            modifier = Modifier.size(40.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "No Chart Frame Analyzed Yet",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Start Live Screen Scan over Quotex or test sample/captured frames in Frame Lab.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onOpenFrameLab,
                            modifier = Modifier.testTag("empty_open_frame_lab_button"),
                        ) {
                            Text("Open Frame Lab")
                        }
                    }
                }
            }
        }
    }
}
