package com.screenlens.v2.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.screenlens.v2.service.CaptureAccessibilityService

class InPlaceOverlay(private val appContext: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeWm: WindowManager? = null
    private var view: InPlaceView? = null
    private var touchWatcher: View? = null
    private var watcherWm: WindowManager? = null

    @Volatile private var hasPatches = false
    @Volatile private var measuredReady = false
    private var measuredDisplayW = 0
    private var measuredDisplayH = 0

    var viewWidth = 0
        private set
    var viewHeight = 0
        private set
    var viewOriginX = 0
        private set
    var viewOriginY = 0
        private set

    val isShowing: Boolean get() = view != null && hasPatches
    val hasCachedGeometry: Boolean
        get() {
            val m = appContext.resources.displayMetrics
            return measuredReady && viewWidth > 0 && viewHeight > 0 &&
                measuredDisplayW == m.widthPixels && measuredDisplayH == m.heightPixels
        }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun ensureWindow(onReady: () -> Unit) = onMain {
        val existing = view
        if (existing != null) {
            if (hasCachedGeometry) {
                onReady()
            } else {
                existing.post { measure(existing); onReady() }
            }
            return@onMain
        }
        addWindow(emptyList(), onReady)
    }

    fun show(patches: List<TextPatch>) = onMain {
        if (patches.isEmpty()) {
            hide()
            return@onMain
        }
        val existing = view
        if (existing != null) {
            existing.setPatches(patches)
            hasPatches = true
            ensureTouchWatcher()
            if (!hasCachedGeometry) measure(existing)
            return@onMain
        }
        addWindow(patches, null)
    }

    private fun addWindow(patches: List<TextPatch>, onReady: (() -> Unit)?) {
        if (view != null) return
        val a11yService = CaptureAccessibilityService.current()
        val hostContext: Context = a11yService ?: appContext
        val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val windowType = if (a11yService != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        val newView = InPlaceView(hostContext)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 1f
            windowAnimations = 0
            dimAmount = 0f
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        newView.setPatches(patches)
        hasPatches = patches.isNotEmpty()
        wm.addView(newView, params)
        activeWm = wm
        view = newView
        if (hasPatches) ensureTouchWatcher()
        newView.post {
            measure(newView)
            onReady?.invoke()
        }
    }

    /**
     * Passive 1x1 sentinel with FLAG_WATCH_OUTSIDE_TOUCH: receives ACTION_OUTSIDE on the exact
     * millisecond the user touches anywhere on the screen to scroll/swipe/close, before touchSlop
     * or Accessibility IPC even fires.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun ensureTouchWatcher() {
        if (touchWatcher != null) return
        val a11yService = CaptureAccessibilityService.current()
        val hostContext: Context = a11yService ?: appContext
        val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val windowType = if (a11yService != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        val watcher = object : View(hostContext) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    InPlaceOverlayController.onOutsideTouch()
                }
                return false
            }
        }
        val lp = WindowManager.LayoutParams(
            1,
            1,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = 0f
            windowAnimations = 0
        }
        runCatching {
            wm.addView(watcher, lp)
            touchWatcher = watcher
            watcherWm = wm
        }
    }

    private fun removeTouchWatcher() {
        val w = touchWatcher ?: return
        val wm = watcherWm
        touchWatcher = null
        watcherWm = null
        if (wm != null) runCatching { wm.removeViewImmediate(w) }
    }

    /** Fast hide: clears & hides in-place without waiting for SurfaceFlinger window teardown. */
    fun hide() = onMain {
        hasPatches = false
        removeTouchWatcher()
        view?.clearPatches()
    }

    /** Full teardown when the service stops. */
    fun destroy() = onMain {
        hasPatches = false
        removeTouchWatcher()
        val existing = view ?: return@onMain
        val wm = activeWm
        view = null
        activeWm = null
        if (wm != null) runCatching { wm.removeViewImmediate(existing) }
    }

    private fun measure(target: InPlaceView) {
        if (target.width <= 0 || target.height <= 0) return
        viewWidth = target.width
        viewHeight = target.height
        val loc = IntArray(2)
        target.getLocationOnScreen(loc)
        viewOriginX = loc[0]
        viewOriginY = loc[1]
        val m = appContext.resources.displayMetrics
        measuredDisplayW = m.widthPixels
        measuredDisplayH = m.heightPixels
        measuredReady = true
    }
}

object InPlaceOverlayHolder {
    private var overlay: InPlaceOverlay? = null
    fun get(context: Context): InPlaceOverlay =
        overlay ?: InPlaceOverlay(context.applicationContext).also { overlay = it }
    fun clear() { overlay?.hide() }
    fun destroy() { overlay?.destroy() }
    val isShowing: Boolean get() = overlay?.isShowing == true
}
