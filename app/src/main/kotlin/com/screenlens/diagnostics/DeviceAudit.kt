package com.screenlens.diagnostics

import android.os.Build
import java.util.Locale

/**
 * Raw device facts read from android.os.Build.
 *
 * This exists to satisfy milestone M0 (device audit). The brief warns that the
 * device API level decides the entire capture architecture, and that the phone
 * must not be assumed to be any particular Android version.
 */
data class DeviceAudit(
    val sdkInt: Int,
    val release: String,
    val manufacturer: String,
    val model: String,
    val supportedAbis: List<String>,
    val buildDisplayId: String,
    val hardware: String,
    val locale: String,
) {
    /** Human-readable statement of which capture architecture this API level forces. */
    val capturePathVerdict: String = when {
        sdkInt >= 34 ->
            "API >= 34: AccessibilityService.takeScreenshot primary. " +
                "A mediaProjection foreground service needs FOREGROUND_SERVICE_MEDIA_PROJECTION " +
                "and a fresh user consent for every capture session."
        sdkInt >= 30 ->
            "API >= 30: AccessibilityService.takeScreenshot is the primary path " +
                "(no per-use consent dialog, system rate limited)."
        else ->
            "API < 30: takeScreenshot does not exist. MediaProjection is the ONLY capture path, " +
                "so a system consent dialog interrupts every capture flow."
    }

    companion object {
        fun read(): DeviceAudit = DeviceAudit(
            sdkInt = Build.VERSION.SDK_INT,
            release = Build.VERSION.RELEASE,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            buildDisplayId = Build.DISPLAY,
            hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL
            } else {
                Build.HARDWARE
            },
            locale = Locale.getDefault().toString(),
        )
    }
}
