package com.screenlens.diagnostics

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityManager
import java.io.File

/**
 * Asks the system which accessibility services it actually knows about.
 *
 * This exists because the OriginOS accessibility settings list and this app disagreed: the service
 * was declared correctly in the manifest (confirmed with aapt2) and visible in
 * `dumpsys package`, yet it never appeared in the settings UI. Rather than iterate blindly against
 * a vendor UI, the app queries AccessibilityManager directly and writes the answer to a file that
 * can be read over adb with `run-as`, which is also the pattern used for trigger events.
 *
 * The raw `capabilities` bitmask is reported rather than a decoded flag, so the output cannot
 * itself be wrong about what the platform said.
 */
object AccessibilityInventory {

    const val FILE_NAME = "accessibility_inventory.txt"

    fun snapshot(context: Context): String {
        val builder = StringBuilder()
        builder.append("package=").append(context.packageName).append('\n')

        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (manager == null) {
            builder.append("AccessibilityManager=unavailable\n")
            return builder.toString()
        }

        val services: List<AccessibilityServiceInfo> = runCatching {
            manager.getInstalledAccessibilityServiceList()
        }.getOrElse { emptyList() }

        builder.append("total_installed_services=").append(services.size).append('\n')

        var ours = 0
        for (info in services) {
            val serviceInfo = info.resolveInfo?.serviceInfo ?: continue
            if (serviceInfo.packageName != context.packageName) continue
            ours++
            builder.append("OURS ")
                .append(serviceInfo.packageName).append('/').append(serviceInfo.name)
                .append(" capabilities=").append(info.capabilities)
                .append('\n')
        }
        builder.append("our_service_count=").append(ours).append('\n')
        return builder.toString()
    }

    fun write(context: Context) {
        runCatching {
            File(context.filesDir, FILE_NAME).writeText(snapshot(context))
        }
    }

    fun read(context: Context): String? =
        runCatching { File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText() }
            .getOrNull()
}
