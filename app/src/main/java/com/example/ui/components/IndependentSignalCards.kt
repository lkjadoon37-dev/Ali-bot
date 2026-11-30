
package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SignalAction
import com.example.model.SignalAnalysisResult

@Composable
fun IndependentSignalCards(
    result: SignalAnalysisResult,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IndependentSignalCard(
            title = "INDICATOR ENGINE",
            signal = result.signal,
            confidence = result.confidencePercent,
            phase = "EMA 9/21 • RSI • MACD • Stochastic",
            summary = result.decisionSummary,
        )

        IndependentSignalCard(
            title = "SMART MONEY (SMC) ENGINE",
            signal = result.smcSignal,
            confidence = result.smcConfidencePercent,
            phase = result.smcStructure,
            summary = result.smcDecisionSummary,
        )

        IndependentSignalCard(
            title = "REVERSAL ENGINE",
            signal = result.reversalSignal,
            confidence = result.reversalConfidencePercent,
            phase = result.reversalPhase,
            summary = result.reversalSummary,
        )
    }
}

@Composable
private fun IndependentSignalCard(
    title: String,
    signal: SignalAction,
    confidence: Int,
    phase: String,
    summary: String,
) {
    val signalColor = when (signal) {
        SignalAction.CALL -> Color(0xFF16A34A)
        SignalAction.PUT -> Color(0xFFDC2626)
        SignalAction.WAIT -> Color(0xFFD97706)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            signalColor.copy(alpha = 0.55f),
        ),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = signal.label,
                    color = signalColor,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                )

                Text(
                    text = "$confidence%",
                    color = signalColor,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(6.dp))

            Text(
                text = phase.ifBlank { "Waiting for setup" },
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = summary,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
    }
}
