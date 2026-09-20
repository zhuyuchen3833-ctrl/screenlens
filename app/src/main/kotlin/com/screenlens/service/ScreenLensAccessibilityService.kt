package com.screenlens.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.mutableStateOf

/**
 * The accessibility service exists for exactly one reason: on API 30+ it is what makes silent
 * screenshots possible through [AccessibilityService.takeScreenshot].
 *
 * It deliberately does **not** set `canRetrieveWindowContent`, because the app never reads the
 * accessibility node tree - it only needs pixels. Requesting less is both a privacy improvement
 * and a smaller surface for a store reviewer to object to.
 *
 * ROMs such as OriginOS kill or freeze background processes aggressively. [connected] tracks the
 * live service instance so the diagnostics screen can report when the service has been killed
 * rather than leaving the user with a bubble that quietly stopped working.
 */
class ScreenLensAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isConnected.value = true
        Log.i(TAG, "accessibility_connected")
    }

    /**
     * Tracks the foreground app and takes any in-place translation off the screen when it changes.
     *
     * The overlay is drawn by a different component, so this is where the app learns that the content
     * underneath is no longer the content it translated.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val foreground = event.packageName?.toString().orEmpty()
        if (foreground.isEmpty() || foreground == packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                lastForegroundPackage = foreground
                val windowClass = event.className?.toString()
                if (!windowClass.isNullOrBlank()) lastWindowClass = windowClass
                com.screenlens.overlay.InPlaceOverlayController.onWindowStateChanged(
                    this,
                    foreground,
                    windowClass,
                )
            }

            // Without this subscription the service is never told about scrolling at all, which is
            // why a patch used to sit over content that had already moved away.
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                // Logged only while a translation is on screen: a scroll event is worthless if it
                // never arrives, and this is the one place that can tell the difference between
                // "the screen did not move" and "we were never told that it did".
                if (com.screenlens.overlay.InPlaceOverlayController.isShowing) {
                    com.screenlens.diagnostics.LongPressRecorder.record(this, "scroll_seen")
                }
                com.screenlens.overlay.InPlaceOverlayController.onScrolled(this)
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        isConnected.value = false
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenLens"

        @Volatile
        private var instance: ScreenLensAccessibilityService? = null

        /** Observable so Compose screens re-render when the service comes and goes. */
        val isConnected = mutableStateOf(false)

        /** Last package the system reported as foreground, used to clear stale overlays. */
        @Volatile
        var lastForegroundPackage: String? = null
            private set

        /** Class of the active window, used to notice a screen change inside one app. */
        @Volatile
        var lastWindowClass: String? = null
            private set

        fun current(): ScreenLensAccessibilityService? = instance

        /**
         * Whether the user has switched this service on in system settings.
         *
         * This is separate from [isConnected]: the setting can say "enabled" while the process has
         * actually been killed by the ROM, and the diagnostics screen needs to show both.
         */
        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, ScreenLensAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            for (entry in splitter) {
                if (ComponentName.unflattenFromString(entry) == expected) return true
            }
            return false
        }

        fun settingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }
}
