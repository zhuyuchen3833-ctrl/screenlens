package com.screenlens.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.screenlens.R
import com.screenlens.diagnostics.DeviceAudit

/**
 * The M0 device audit, kept in the app so the same facts can be confirmed on the phone itself even
 * when adb is unavailable.
 */
@Composable
fun DeviceAuditSection(audit: DeviceAudit) {
    Column {
        InfoRow(stringResource(R.string.device_api), audit.sdkInt.toString())
        InfoRow(stringResource(R.string.device_release), audit.release)
        InfoRow(stringResource(R.string.device_manufacturer), audit.manufacturer)
        InfoRow(stringResource(R.string.device_model), audit.model)
        InfoRow(stringResource(R.string.device_abis), audit.supportedAbis.joinToString(", "))
        InfoRow(stringResource(R.string.device_display), audit.buildDisplayId)
        InfoRow(stringResource(R.string.device_hardware), audit.hardware)
        InfoRow(stringResource(R.string.device_locale), audit.locale)
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.device_verdict),
            style = MaterialTheme.typography.titleSmall,
        )
        BodyText(audit.capturePathVerdict)
    }
}
