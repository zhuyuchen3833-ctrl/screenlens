package com.screenlens.v2.overlay

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicLong

object InPlaceOverlayController {
    private const val TAG = "ScreenLensV2"
    private var shownPackage: String? = null
    private var shownWindow: String? = null
    private var shownWindowId: Int = -1
    private var shownAtMs: Long = 0L

    /** Incremented on every clear so in-flight translations never re-open a stale overlay. */
    private val epoch = AtomicLong(0L)
    val clearEpoch: Long get() = epoch.get()

    val isShowing: Boolean get() = InPlaceOverlayHolder.isShowing

    fun markShownFor(pkg: String?, windowClass: String?, windowId: Int = -1) {
        shownPackage = pkg
        shownWindow = windowClass
        shownWindowId = windowId
        shownAtMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "overlay_shown pkg=$pkg win=$windowClass winId=$windowId epoch=${epoch.get()}")
    }

    fun onWindowStateChanged(
        pkg: String,
        windowClass: String?,
        windowId: Int = -1,
        isFullScreen: Boolean = false,
    ) {
        val shown = shownPackage ?: return
        if (pkg != shown) {
            clearNow("pkg_changed:$pkg")
            return
        }
        // Any transition to a distinct windowId clears immediately even if class name matches.
        if (shownWindowId >= 0 && windowId >= 0 && windowId != shownWindowId) {
            clearNow("win_id_changed:$windowId")
            return
        }
        val currentWin = shownWindow
        if (!windowClass.isNullOrBlank() && currentWin != null && windowClass != currentWin) {
            clearNow("win_changed:$windowClass")
            return
        }
        // Even if the reported class matches (e.g. an intermediate Activity didn't emit a windowId
        // or updated late), a full-screen Activity window transition after the overlay settled
        // means the user navigated back or opened another instance of the same Activity.
        val visibleMs = SystemClock.elapsedRealtime() - shownAtMs
        if (isFullScreen && visibleMs > 150L) {
            clearNow("win_fullscreen_transition:${windowClass ?: "unknown"}")
        }
    }

    fun onScrolled(scrollDeltaX: Int, scrollDeltaY: Int) {
        if (!InPlaceOverlayHolder.isShowing) {
            // Still invalidate any in-flight translation triggered right before scrolling.
            if (scrollDeltaX != 0 || scrollDeltaY != 0) epoch.incrementAndGet()
            return
        }
        if (scrollDeltaX == 0 && scrollDeltaY == 0) return
        clearNow("scroll:dx=$scrollDeltaX,dy=$scrollDeltaY")
    }

    fun onBackPressed() {
        val hadActive = InPlaceOverlayHolder.isShowing || shownPackage != null
        epoch.incrementAndGet()
        if (hadActive) clearNow("key_back")
    }

    fun onViewClicked(pkg: String) {
        if (!InPlaceOverlayHolder.isShowing) return
        // User tapped a button (e.g., Close Image / Exit / tab) inside the app underneath.
        if (shownPackage == null || pkg == shownPackage) {
            clearNow("view_clicked:$pkg")
        }
    }

    fun onPaneChanged(pkg: String) {
        if (!InPlaceOverlayHolder.isShowing) return
        if (shownPackage == null || pkg == shownPackage) {
            clearNow("pane_changed:$pkg")
        }
    }

    fun onOutsideTouch() {
        val hadActive = InPlaceOverlayHolder.isShowing || shownPackage != null
        epoch.incrementAndGet()
        if (hadActive) clearNow("touch_outside")
    }

    fun clear() = clearNow("manual")

    private fun clearNow(reason: String) {
        epoch.incrementAndGet()
        val t0 = SystemClock.elapsedRealtimeNanos()
        val wasShowing = InPlaceOverlayHolder.isShowing
        val visibleMs = if (shownAtMs > 0L) SystemClock.elapsedRealtime() - shownAtMs else -1L
        InPlaceOverlayHolder.clear()
        shownPackage = null
        shownWindow = null
        shownWindowId = -1
        shownAtMs = 0L
        if (wasShowing) {
            val us = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000L
            Log.i(TAG, "overlay_cleared reason=$reason visible_ms=$visibleMs dispatch_us=$us")
        }
    }
}
