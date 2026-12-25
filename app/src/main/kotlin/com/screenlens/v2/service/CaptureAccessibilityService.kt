package com.screenlens.v2.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.screenlens.v2.overlay.InPlaceOverlayController

class CaptureAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event != null &&
            event.keyCode == KeyEvent.KEYCODE_BACK &&
            event.action == KeyEvent.ACTION_DOWN
        ) {
            InPlaceOverlayController.onBackPressed()
        }
        // Always return false so the system/app handles Back normally.
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return

        // Ignore transient system bars / IME popups so they never overwrite the real foreground app.
        val isTransientSystem = pkg == "com.android.systemui" ||
            pkg == "android" ||
            pkg.contains("inputmethod")

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (isTransientSystem) return
                val cls = event.className?.toString()
                val wid = event.windowId
                val full = event.isFullScreen
                if (full || !cls.isNullOrBlank()) {
                    lastForegroundPackage = pkg
                    if (!cls.isNullOrBlank()) lastWindowClass = cls
                    if (wid >= 0) lastWindowId = wid
                    if (InPlaceOverlayController.isShowing) {
                        Log.i("ScreenLensV2", "event_window pkg=$pkg cls=$cls wid=$wid full=$full")
                    }
                    InPlaceOverlayController.onWindowStateChanged(pkg, cls, wid, full)
                }
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (isTransientSystem) return
                if (InPlaceOverlayController.isShowing) {
                    Log.i("ScreenLensV2", "event_scroll pkg=$pkg dx=${event.scrollDeltaX} dy=${event.scrollDeltaY}")
                }
                InPlaceOverlayController.onScrolled(event.scrollDeltaX, event.scrollDeltaY)
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (isTransientSystem) return
                if (InPlaceOverlayController.isShowing) {
                    Log.i("ScreenLensV2", "event_click pkg=$pkg")
                }
                InPlaceOverlayController.onViewClicked(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (isTransientSystem || !InPlaceOverlayController.isShowing) return
                val types = event.contentChangeTypes
                val paneMask = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED or
                    AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED
                if ((types and paneMask) != 0) {
                    Log.i("ScreenLensV2", "event_pane pkg=$pkg types=$types")
                    InPlaceOverlayController.onPaneChanged(pkg)
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var instance: CaptureAccessibilityService? = null
        @Volatile var lastForegroundPackage: String? = null
            private set
        @Volatile var lastWindowClass: String? = null
            private set
        @Volatile var lastWindowId: Int = -1
            private set

        fun current(): CaptureAccessibilityService? = instance
        val isConnected: Boolean get() = instance != null

        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, CaptureAccessibilityService::class.java)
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
