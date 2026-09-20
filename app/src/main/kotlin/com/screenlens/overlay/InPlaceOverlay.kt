package com.screenlens.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager

/**
 * Owns the single window that carries every in-place replacement.
 *
 * The window is deliberately **not touchable**: the point is to replace text, not to intercept
 * anything. It is not focusable either, so it cannot take the keyboard from the app underneath. That
 * is the opposite trade-off to the bubble, which must be touchable but must not be touch-modal.
 *
 * It is sized to fill the display and positioned at the origin; whether that origin matches the
 * captured image's origin is what the calibration step measures.
 */
class InPlaceOverlay(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val mainHandler = Handler(Looper.getMainLooper())

    private var view: InPlaceView? = null

    /**
     * WindowManager must be driven from a thread with a Looper, and callers reach this class from
     * worker threads (the translation callback runs on an executor). Marshalling here means callers
     * do not have to know that, which is the point - the alternative was a runtime crash that looked
     * like a permissions problem.
     */
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    var lastViewWidth: Int = 0
        private set
    var lastViewHeight: Int = 0
        private set
    var lastViewOriginX: Int = 0
        private set
    var lastViewOriginY: Int = 0
        private set

    val isShowing: Boolean get() = view != null

    /**
     * Creates the window if needed and calls [onReady] once its real geometry has been measured.
     *
     * The pipeline needs the origin and size *before* it can convert any box into view coordinates,
     * and those are only known after the window has been laid out. Assuming them would reintroduce
     * exactly the 126 px error the calibration step was run to eliminate.
     */
    fun ensureWindow(onReady: () -> Unit) = onMain {
        ensureWindowInternal(onReady)
    }

    private fun ensureWindowInternal(onReady: () -> Unit) {
        val existing = view
        if (existing != null) {
            existing.post {
                measure(existing)
                onReady()
            }
            return
        }
        showInternal(emptyList(), onReady)
    }

    fun show(patches: List<TextPatch>) = onMain {
        showInternal2(patches)
    }

    private fun showInternal2(patches: List<TextPatch>) {
        if (patches.isEmpty()) {
            hide()
            return
        }

        val existing = view
        if (existing != null) {
            existing.setPatches(patches)
            measure(existing)
            return
        }

        showInternal(patches, null)
    }

    private fun showInternal(patches: List<TextPatch>, onReady: (() -> Unit)?) {
        // Re-entrancy guard: ensureWindow and show can both arrive here, and adding the same window
        // twice would throw for a reason that has nothing to do with the caller's intent.
        if (view != null) return

        val newView = InPlaceView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Pinned explicitly. A window can otherwise inherit an enter animation or a non-unit
            // alpha, and the symptom is exactly "the patch is drawn but the content underneath still
            // shows through", which is indistinguishable from a drawing bug.
            alpha = 1.0f
            windowAnimations = 0
            dimAmount = 0f
        }

        newView.setPatches(patches)
        try {
            windowManager.addView(newView, params)
        } catch (e: Exception) {
            // The exception type is the diagnosis, so it is carried into the message rather than
            // being flattened into a guess about permissions.
            throw IllegalStateException(
                "addView failed: " + e.javaClass.name + ": " + e.message +
                    " | canDrawOverlays=" +
                    android.provider.Settings.canDrawOverlays(context.applicationContext) +
                    " | type=" + params.type +
                    " | size=" + params.width + "x" + params.height,
                e,
            )
        }
        view = newView
        newView.post {
            measure(newView)
            onReady?.invoke()
        }
    }

    fun hide() = onMain {
        val existing = view ?: return@onMain
        view = null
        runCatching { windowManager.removeView(existing) }
    }

    /** Reads back where the window actually landed, rather than assuming it covers the display. */
    private fun measure(target: InPlaceView) {
        lastViewWidth = target.width
        lastViewHeight = target.height
        val origin = IntArray(2)
        target.getLocationOnScreen(origin)
        lastViewOriginX = origin[0]
        lastViewOriginY = origin[1]
    }
}
