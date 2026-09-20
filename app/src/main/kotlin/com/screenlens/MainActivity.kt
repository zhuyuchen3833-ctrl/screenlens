package com.screenlens

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.screenlens.answer.AnswerStore
import com.screenlens.diagnostics.AccessibilityInventory
import com.screenlens.diagnostics.DeviceAudit
import com.screenlens.translate.TranslationStore
import com.screenlens.service.OverlayService
import com.screenlens.service.ScreenLensAccessibilityService


class MainActivity : ComponentActivity() {

    /**
     * Bumped in onResume so the Compose UI re-reads system permission state after the user
     * returns from a system settings page.
     */
    private var permissionTick by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TranslationStore.load(this)
        AnswerStore.load(this)
        com.screenlens.settings.TriggerModeStore.load(this)
        handleDebugIntent(intent)
        val audit = DeviceAudit.read()

        // The packs ship inside the APK but have to be copied out before ONNX Runtime can open them.
        // Done on a background thread because the largest is 238 MB, and only once.
        Thread({
            com.screenlens.translate.offline.BundledPacks.ensureAll(applicationContext)
        }, "unpack-packs").start()
        setContent {
            com.screenlens.ui.ScreenLensApp(
                audit = audit,
                permissionTick = permissionTick,
                onOpenOverlaySettings = { openOverlaySettings() },
                onOpenAccessibilitySettings = {
                    startActivity(ScreenLensAccessibilityService.settingsIntent())
                },
                onStartBubble = { OverlayService.start(this) },
                onStopBubble = { OverlayService.stop(this) },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDebugIntent(intent)
    }

    /**
     * Debug builds only. This is a test hook for a device whose touch injection does not reach
     * Compose buttons; a release build has no path to it at all.
     */
    private fun handleDebugIntent(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val action = intent?.getStringExtra(com.screenlens.debug.DebugEntryPoint.EXTRA_ACTION)
        if (!action.isNullOrBlank()) {
            com.screenlens.debug.DebugEntryPoint.handle(this, action, intent)
        }
    }

    override fun onResume() {
        super.onResume()
        permissionTick++
        // Keep the on-disk inventory current; it is the debugging channel that works on this ROM,
        // where app-level logcat is dropped.
        AccessibilityInventory.write(this)
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + packageName),
        )
        startActivity(intent)
    }
}
