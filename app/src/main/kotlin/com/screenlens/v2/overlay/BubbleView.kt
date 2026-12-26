package com.screenlens.v2.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.hypot

class BubbleView(
    context: Context,
    private val onTap: () -> Unit,
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val edgeMargin = (8f * density).toInt()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 0, 0, 0)
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(238, 255, 255, 255) // Frosted Light Mica disc
    }
    private val innerSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(228, 15, 118, 110) // #0F766E calm teal ring
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }
    private val activeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 79, 70, 229) // #4F46E5 indigo active/translating indicator
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val pressGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 15, 118, 110)
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
    }
    private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#12151A")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val scanLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F766E")
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var pressed = false
    private var active = false

    fun bind(windowManager: WindowManager, params: WindowManager.LayoutParams) {
        wm = windowManager
        lp = params
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy) - 3.5f * density

        // Subtle drop shadow + frosted Light Mica body + specular rim
        canvas.drawCircle(cx, cy + 2f * density, r + 1.2f * density, shadowPaint)
        canvas.drawCircle(cx, cy, r, bodyPaint)
        canvas.drawCircle(cx, cy + 0.5f * density, r - 1.2f * density, innerSheenPaint)
        if (pressed) {
            canvas.drawCircle(cx, cy, r + 1.8f * density, pressGlowPaint)
        }
        canvas.drawCircle(cx, cy, r, if (active) activeRingPaint else outerRingPaint)

        // ScreenLens inner mark: graphite lens ring + accent scan dashes
        scanLinePaint.color = Color.parseColor(if (active) "#4F46E5" else "#0F766E")
        val lensR = r * 0.34f
        canvas.drawCircle(cx, cy, lensR, lensPaint)
        val dashGap = lensR + 2.8f * density
        val dashOuter = r * 0.72f
        canvas.drawLine(cx - dashOuter, cy, cx - dashGap, cy, scanLinePaint)
        canvas.drawLine(cx + dashGap, cy, cx + dashOuter, cy, scanLinePaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val params = lp ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                pressed = true
                animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val m = context.resources.displayMetrics
                    params.x = (startX + dx.toInt()).coerceIn(edgeMargin, (m.widthPixels - width - edgeMargin).coerceAtLeast(edgeMargin))
                    params.y = (startY + dy.toInt()).coerceIn(edgeMargin, (m.heightPixels - height - edgeMargin).coerceAtLeast(edgeMargin))
                    runCatching { wm?.updateViewLayout(this, params) }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                pressed = false
                animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                invalidate()
                if (dragging) {
                    val sw = context.resources.displayMetrics.widthPixels
                    params.x = if (params.x + width / 2 < sw / 2) {
                        edgeMargin
                    } else {
                        (sw - width - edgeMargin).coerceAtLeast(edgeMargin)
                    }
                    runCatching { wm?.updateViewLayout(this, params) }
                } else {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onTap()
                }
                dragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = false
                dragging = false
                animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

class OverlayManager(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var bubble: BubbleView? = null
    val isVisible: Boolean get() = bubble != null

    fun show(onTap: () -> Unit) {
        if (bubble != null) return
        val m = context.resources.displayMetrics
        val size = (50 * m.density).toInt()
        val margin = (8 * m.density).toInt()
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (m.widthPixels - size - margin).coerceAtLeast(margin)
            y = (m.heightPixels * 0.44f).toInt()
        }
        val view = BubbleView(context, onTap = onTap)
        wm.addView(view, lp)
        view.bind(wm, lp)
        bubble = view
    }

    fun setActive(active: Boolean) {
        bubble?.setActive(active)
    }

    fun hide() {
        val v = bubble ?: return
        bubble = null
        runCatching { wm.removeView(v) }
    }
}
