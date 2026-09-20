package com.screenlens.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.hypot

/**
 * The draggable, long-pressable trigger bubble.
 *
 * Behaviour required by the brief (section 4.2, MODE_LONG_PRESS):
 *  - a long press of [longPressTimeoutMs] fires [onLongPress] with haptic feedback;
 *  - movement past the system touch slop turns the gesture into a drag instead;
 *  - the bubble snaps to the nearest horizontal edge when released.
 *
 * The window is deliberately NOT focusable and NOT touch-modal, so touches outside the bubble's
 * own bounds are delivered to the app underneath rather than being swallowed. FLAG_NOT_TOUCHABLE
 * must therefore never be set on this window - it would make the bubble itself untouchable -
 * while genuinely non-interactive overlay windows do set it.
 */
class BubbleView(
    context: Context,
    private val longPressTimeoutMs: Long = DEFAULT_LONG_PRESS_MS,
    private val onLongPress: () -> Unit,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 26, 115, 232)
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    private var windowManager: WindowManager? = null
    private var windowParams: WindowManager.LayoutParams? = null

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragging = false
    private var longPressFired = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val longPressRunnable = Runnable {
        longPressFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPress()
    }

    /** Must be called before the view is added to the window manager. */
    fun bind(wm: WindowManager, params: WindowManager.LayoutParams) {
        windowManager = wm
        windowParams = params
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy) - ringPaint.strokeWidth
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius, ringPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragStartX = windowParams?.x ?: 0
                dragStartY = windowParams?.y ?: 0
                dragging = false
                longPressFired = false
                postDelayed(longPressRunnable, longPressTimeoutMs)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                }
                if (dragging) {
                    val params = windowParams ?: return true
                    params.x = dragStartX + dx.toInt()
                    params.y = dragStartY + dy.toInt()
                    runCatching { windowManager?.updateViewLayout(this, params) }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragging) snapToNearestEdge()
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    private fun snapToNearestEdge() {
        val params = windowParams ?: return
        val wm = windowManager ?: return
        val screenWidth = context.resources.displayMetrics.widthPixels
        params.x = if (params.x + width / 2 < screenWidth / 2) {
            0
        } else {
            (screenWidth - width).coerceAtLeast(0)
        }
        runCatching { wm.updateViewLayout(this, params) }
    }

    companion object {
        const val DEFAULT_LONG_PRESS_MS = 400L
    }
}
