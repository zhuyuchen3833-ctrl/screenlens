package com.screenlens.overlay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.screenlens.diagnostics.LongPressRecorder

/**
 * Decides when an in-place translation must be taken off the screen.
 *
 * A patch sits exactly where the original text was, so the moment the screen moves it describes
 * content that is no longer there. A stale translation is worse than no translation, because it
 * looks authoritative.
 *
 * Three things invalidate a patch, and they are not equally easy to detect:
 *
 *  1. **A different app comes to the front.** Accessibility reports the package, so this is exact.
 *  2. **A different screen inside the same app.** Accessibility reports the active window class,
 *     which changes when a new activity or dialog appears. Navigation inside one window that neither
 *     scrolls nor announces itself cannot be detected this way.
 *  3. **The screen scrolls.** The content moves under fixed patches, so they are wrong immediately.
 *     The service subscribes to typeViewScrolled for exactly this reason: without it the service
 *     never hears about scrolling at all, which is why patches used to survive a scroll forever.
 *
 * Clearing is **debounced rather than immediate**. Both signals arrive in bursts and a scroll
 * produces a stream of events, so clearing on the first would remove the overlay before the movement
 * had finished. The overlay goes once the events stop for SETTLE_MS.
 */
object InPlaceOverlayController {

    /** How long the screen must be still before the stale overlay is removed. */
    private const val SETTLE_MS = 600L

    private val handler = Handler(Looper.getMainLooper())

    private var shownForPackage: String? = null
    private var shownForWindowClass: String? = null
    private var shownAtMs: Long = 0L

    private var pendingReason: String = "screen settled elsewhere"

    val isShowing: Boolean get() = InPlaceOverlayHolder.isShowing

    fun markShownFor(context: Context, targetPackage: String?, windowClass: String?) {
        applicationContext = context.applicationContext
        handler.removeCallbacks(pendingClear)
        shownForPackage = targetPackage
        shownForWindowClass = windowClass
        shownAtMs = SystemClock.elapsedRealtime()
    }

    /**
     * Called for every foreground package change. Clears only when the package genuinely differs, so
     * our own activity coming to the front while the overlay is being drawn does not wipe it.
     */
    fun onForegroundPackageChanged(context: Context, packageName: String) {
        val shown = shownForPackage ?: return
        if (packageName == shown) return
        handler.removeCallbacks(pendingClear)
        clearNow(context, "package_changed to " + packageName)
    }

    /**
     * Called when a new window becomes active. A different class means a different screen, even when
     * the app itself has not changed.
     */
    fun onWindowStateChanged(context: Context, packageName: String, windowClass: String?) {
        val shown = shownForPackage ?: return
        if (packageName != shown) {
            handler.removeCallbacks(pendingClear)
            clearNow(context, "package_changed to " + packageName)
            return
        }
        if (windowClass.isNullOrBlank()) return
        val current = shownForWindowClass ?: return
        if (windowClass == current) return
        scheduleClear(context, "window_changed to " + windowClass)
    }


    /**
     * Called when the screen scrolls. The events arrive as a burst while the finger moves, so the
     * clear is deferred until they stop.
     */
    fun onScrolled(context: Context) {
        if (shownForPackage == null || !InPlaceOverlayHolder.isShowing) return
        scheduleClear(context, "screen scrolled")
    }

    /**
     * Defers the clear until the events stop.
     *
     * A single runnable is reused and cancelled by identity, so each new event replaces the pending
     * clear rather than adding another one; only the reason it will be logged with changes.
     */
    private fun scheduleClear(context: Context, reason: String) {
        handler.removeCallbacks(pendingClear)
        applicationContext = context.applicationContext
        handler.postDelayed(pendingClear, SETTLE_MS)
        pendingReason = reason
    }

    private val pendingClear: Runnable = object : Runnable {
        override fun run() {
            clearNow(applicationContext, pendingReason)
        }
    }

    private var applicationContext: Context? = null

    fun clear(context: Context, reason: String) {
        handler.removeCallbacks(pendingClear)
        clearNow(context, reason)
    }

    private fun clearNow(context: Context?, reason: String) {
        val target = context ?: applicationContext ?: return
        if (!InPlaceOverlayHolder.isShowing) {
            shownForPackage = null
            shownForWindowClass = null
            return
        }
        val visibleFor = SystemClock.elapsedRealtime() - shownAtMs
        InPlaceOverlayHolder.clear()
        shownForPackage = null
        shownForWindowClass = null
        // Recorded with how long it stayed up, so "it vanished too fast" can be told apart from
        // "it never appeared" without guessing.
        LongPressRecorder.record(
            target,
            "inplace_cleared " + reason + " after " + visibleFor + "ms",
        )
    }


}
