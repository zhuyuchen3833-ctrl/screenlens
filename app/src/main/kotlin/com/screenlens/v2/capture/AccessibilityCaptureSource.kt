package com.screenlens.v2.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Display
import com.screenlens.v2.service.CaptureAccessibilityService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object AccessibilityCaptureSource {
    private const val TIMEOUT_MS = 5_000L
    private val captureExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "v2-capture-decode").apply { isDaemon = true }
    }

    fun capture(callback: (CaptureOutcome) -> Unit) {
        val service = CaptureAccessibilityService.current()
        if (service == null) {
            callback(CaptureOutcome.Failure(CaptureFailure.SERVICE_NOT_RUNNING, "无障碍服务未连接"))
            return
        }

        val startedAt = System.currentTimeMillis()
        val mainHandler = Handler(Looper.getMainLooper())
        val delivered = AtomicBoolean(false)
        var timeout: Runnable? = null

        fun deliver(outcome: CaptureOutcome) {
            if (!delivered.compareAndSet(false, true)) return
            timeout?.let { mainHandler.removeCallbacks(it) }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                callback(outcome)
            } else {
                mainHandler.post { callback(outcome) }
            }
        }

        val timeoutTask = Runnable {
            deliver(CaptureOutcome.Failure(CaptureFailure.TIMEOUT, "截图超时"))
        }
        timeout = timeoutTask
        mainHandler.postDelayed(timeoutTask, TIMEOUT_MS)

        val cb = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer = result.hardwareBuffer
                if (delivered.get()) {
                    runCatching { buffer.close() }
                    return
                }
                val outcome = try {
                    val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        ?.copy(Bitmap.Config.ARGB_8888, false)
                    if (bitmap == null) {
                        CaptureOutcome.Failure(CaptureFailure.UNKNOWN, "截图缓冲解码失败")
                    } else {
                        CaptureOutcome.Success(
                            bitmap = bitmap,
                            latencyMs = System.currentTimeMillis() - startedAt,
                            originalWidth = bitmap.width,
                            originalHeight = bitmap.height,
                        )
                    }
                } catch (t: Throwable) {
                    CaptureOutcome.Failure(CaptureFailure.UNKNOWN, "截图失败: ${t.message}")
                } finally {
                    runCatching { buffer.close() }
                }
                deliver(outcome)
            }

            override fun onFailure(errorCode: Int) {
                val reason = when (errorCode) {
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> CaptureFailure.PERMISSION_DENIED
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> CaptureFailure.RATE_LIMITED
                    else -> CaptureFailure.UNKNOWN
                }
                deliver(CaptureOutcome.Failure(reason, "截图错误码: $errorCode"))
            }
        }

        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, captureExecutor, cb)
        } catch (t: Throwable) {
            deliver(CaptureOutcome.Failure(CaptureFailure.UNKNOWN, "takeScreenshot 异常: ${t.message}"))
        }
    }
}
