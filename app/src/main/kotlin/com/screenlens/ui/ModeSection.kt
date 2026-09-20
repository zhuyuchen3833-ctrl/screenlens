package com.screenlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.screenlens.R
import com.screenlens.realtime.RealtimeStats
import com.screenlens.service.OverlayService
import com.screenlens.settings.TriggerMode
import com.screenlens.settings.TriggerModeStore

/**
 * Asks the user how they want ScreenLens to behave, instead of deciding for them.
 *
 * The human asked for this choice explicitly: real-time translation, or self-directed use where the
 * user decides when and what to translate. Brief 4.2 asks for the same and adds three rules: the
 * real-time mode must be started deliberately, must warn about battery and heat the first time, and
 * must be visible while it runs.
 */
@Composable
fun ModeSection() {
    val context = LocalContext.current
    var showHeatWarning by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BodyText(stringResource(R.string.mode_current, stringResource(modeLabel(TriggerModeStore.mode))))

        TriggerMode.entries.forEach { candidate ->
            val selected = TriggerModeStore.mode == candidate
            Row(
                modifier = Modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (selected) "\u25CF" else "\u25CB",
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(text = stringResource(modeLabel(candidate)), style = MaterialTheme.typography.bodyLarge)
            }
            BodyText(stringResource(modeDesc(candidate)))
            if (!selected) {
                ActionButton(onClick = {
                    if (candidate == TriggerMode.REALTIME && !TriggerModeStore.batteryWarningAcknowledged) {
                        showHeatWarning = true
                    } else {
                        TriggerModeStore.setMode(context, candidate)
                    }
                }) { Text(text = stringResource(R.string.mode_use)) }
            }
            Spacer(Modifier.height(2.dp))
        }

        if (TriggerModeStore.mode == TriggerMode.REALTIME) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.mode_fps),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 5).forEach { fps ->
                    ActionButton(
                        onClick = { TriggerModeStore.setTargetFps(context, fps) },
                        enabled = !TriggerModeStore.realtimeRunning,
                    ) { Text(text = stringResource(R.string.mode_fps_value, fps)) }
                }
            }
            BodyText(stringResource(R.string.mode_rate_note))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    onClick = { OverlayService.startRealtime(context) },
                    enabled = !TriggerModeStore.realtimeRunning,
                ) { Text(text = stringResource(R.string.realtime_start)) }
                ActionButton(
                    onClick = { OverlayService.stopRealtime(context) },
                    enabled = TriggerModeStore.realtimeRunning,
                ) { Text(text = stringResource(R.string.realtime_stop)) }
            }
            BodyText(
                stringResource(
                    if (TriggerModeStore.realtimeRunning) {
                        R.string.realtime_running
                    } else {
                        R.string.realtime_not_running
                    },
                ),
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.measured_title),
                style = MaterialTheme.typography.titleSmall,
            )
            BodyText(
                stringResource(
                    R.string.measured_loop,
                    format(RealtimeStats.measuredFps),
                    RealtimeStats.iterations,
                ),
            )
            BodyText(
                stringResource(
                    R.string.measured_useful,
                    format(RealtimeStats.measuredUsefulFps),
                    RealtimeStats.usefulIterations,
                ),
            )
            BodyText(
                stringResource(
                    R.string.measured_frame,
                    RealtimeStats.lastFrameMs,
                    RealtimeStats.averageFrameMs,
                ),
            )
            BodyText(
                stringResource(
                    R.string.measured_change,
                    (RealtimeStats.lastChangedFraction * 100f).toInt(),
                    RealtimeStats.lastOcrBlocks,
                ),
            )
            BodyText(RealtimeStats.lastNote)
        }
    }

    if (showHeatWarning) {
        AlertDialog(
            onDismissRequest = { showHeatWarning = false },
            title = { Text(text = stringResource(R.string.warning_title)) },
            text = { Text(text = stringResource(R.string.warning_body)) },
            confirmButton = {
                TextButton(onClick = {
                    TriggerModeStore.acknowledgeBatteryWarning(context)
                    TriggerModeStore.setMode(context, TriggerMode.REALTIME)
                    showHeatWarning = false
                }) { Text(text = stringResource(R.string.warning_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { showHeatWarning = false }) {
                    Text(text = stringResource(R.string.cancel))
                }
            },
        )
    }
}

private fun modeLabel(mode: TriggerMode): Int = when (mode) {
    TriggerMode.MANUAL -> R.string.mode_manual_label
    TriggerMode.REALTIME -> R.string.mode_realtime_label
}

private fun modeDesc(mode: TriggerMode): Int = when (mode) {
    TriggerMode.MANUAL -> R.string.mode_manual_desc
    TriggerMode.REALTIME -> R.string.mode_realtime_desc
}

private fun format(value: Float): String = String.format("%.2f", value.toDouble())
