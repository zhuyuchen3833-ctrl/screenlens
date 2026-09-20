package com.screenlens.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import com.screenlens.R

/**
 * Owns every overlay window.
 *
 * The brief requires that all overlay windows use TYPE_APPLICATION_OVERLAY and are created only
 * after Settings.canDrawOverlays() has returned true. Callers check that permission first;
 * [addBubble] throws rather than failing silently, so a missing permission surfaces as an
 * explicit error instead of a bubble that never appears.
 */
class OverlayManager(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var bubbleView: BubbleView? = null

    val isBubbleVisible: Boolean get() = bubbleView != null

    // The callback is deliberately the LAST parameter so callers can use a trailing lambda.
    fun addBubble(
        longPressTimeoutMs: Long = BubbleView.DEFAULT_LONG_PRESS_MS,
        onLongPress: () -> Unit,
    ) {
        if (bubbleView != null) return

        val size = context.resources.getDimensionPixelSize(R.dimen.bubble_size)
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // NOT_FOCUSABLE: never take input focus or the keyboard from the app underneath.
            // NOT_TOUCH_MODAL: touches outside our bounds reach the app underneath.
            // NOT_TOUCHABLE is intentionally absent - this window must receive its own touches.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = context.resources.displayMetrics.heightPixels / 3
        }

        val view = BubbleView(context, longPressTimeoutMs, onLongPress)
        try {
            windowManager.addView(view, params)
        } catch (e: Exception) {
            throw IllegalStateException(
                "Could not add the overlay bubble. Is SYSTEM_ALERT_WINDOW granted?",
                e,
            )
        }
        view.bind(windowManager, params)
        bubbleView = view
    }

    fun removeBubble() {
        val view = bubbleView ?: return
        bubbleView = null
        runCatching { windowManager.removeView(view) }
    }
}
