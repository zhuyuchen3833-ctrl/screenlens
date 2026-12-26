package com.screenlens.v2.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import com.screenlens.v2.MainActivity
import com.screenlens.v2.R
import com.screenlens.v2.capture.AccessibilityCaptureSource
import com.screenlens.v2.capture.CaptureOutcome
import com.screenlens.v2.ocr.ImageOps
import com.screenlens.v2.ocr.MlKitOcrEngine
import com.screenlens.v2.ocr.OcrBlock
import com.screenlens.v2.ocr.OcrOutcome
import com.screenlens.v2.overlay.InPlaceOverlayController
import com.screenlens.v2.overlay.InPlaceOverlayHolder
import com.screenlens.v2.overlay.OverlayManager
import com.screenlens.v2.overlay.OverlayMapping
import com.screenlens.v2.overlay.PatchColorSampler
import com.screenlens.v2.overlay.TextPatch
import com.screenlens.v2.translate.BlockTranslationOutcome
import com.screenlens.v2.translate.BlockTranslationService
import com.screenlens.v2.translate.Ct2PackManager
import com.screenlens.v2.translate.EngineChoice
import com.screenlens.v2.translate.LanguageRouter
import com.screenlens.v2.translate.TranslationStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class OverlayService : Service() {

    private lateinit var overlayManager: OverlayManager
    private val generation = AtomicLong(0L)
    @Volatile private var lastFinalGen = -1L
    @Volatile private var isTranslating = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "v2-route-sample").apply { isDaemon = true }
    }

    override fun onCreate() {
        super.onCreate()
        TranslationStore.load(this)
        overlayManager = OverlayManager(this)
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification())
        if (!overlayManager.isVisible) {
            try {
                overlayManager.show { onBubbleTap() }
            } catch (_: Throwable) {
                Toast.makeText(this, "需要悬浮窗权限", Toast.LENGTH_LONG).show()
                stopSelf()
                return START_NOT_STICKY
            }
            if (TranslationStore.engineChoice == EngineChoice.OFFLINE) {
                val dir = LanguageRouter.effectiveDirection()
                Ct2PackManager.warmUpAsync(this, dir.sourceLanguage, dir.targetLanguage)
            }
        }
        return START_STICKY
    }

    private fun finishRun(gen: Long) {
        if (generation.get() == gen) {
            isTranslating = false
            mainHandler.post { overlayManager.setActive(false) }
        }
    }

    private fun onBubbleTap() {
        // Single-tap toggle: tap again while translating or showing overlay to cancel & clear immediately.
        if (isTranslating || InPlaceOverlayController.isShowing) {
            val wasTranslating = isTranslating
            generation.incrementAndGet()
            isTranslating = false
            overlayManager.setActive(false)
            InPlaceOverlayController.clear()
            if (wasTranslating) {
                Toast.makeText(this, "已取消翻译", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val gen = generation.incrementAndGet()
        isTranslating = true
        overlayManager.setActive(true)
        val epoch = InPlaceOverlayController.clearEpoch
        val capturedPkg = CaptureAccessibilityService.lastForegroundPackage
        val capturedWin = CaptureAccessibilityService.lastWindowClass
        val capturedWinId = CaptureAccessibilityService.lastWindowId
        val totalStart = System.currentTimeMillis()

        AccessibilityCaptureSource.capture { cap ->
            if (cap !is CaptureOutcome.Success) {
                finishRun(gen)
                if (cap is CaptureOutcome.Failure) {
                    Log.w("ScreenLensV2", "pipeline_capture_fail ${cap.reason} ${cap.message}")
                    Toast.makeText(this, cap.message, Toast.LENGTH_SHORT).show()
                }
                return@capture
            }
            Log.i("ScreenLensV2", "pipeline_capture_ok ${cap.originalWidth}x${cap.originalHeight} ${cap.latencyMs}ms")
            if (generation.get() != gen) {
                cap.bitmap.recycle()
                return@capture
            }

            worker.execute {
                val scaled = ImageOps.downscale(cap.bitmap)
                if (ImageOps.isBlankFrame(scaled)) {
                    scaled.recycle()
                    finishRun(gen)
                    TranslationStore.updateSummary("检测到受保护的黑屏画面 (FLAG_SECURE)")
                    return@execute
                }
                val hint = LanguageRouter.effectiveDirection().sourceLanguage
                MlKitOcrEngine.recognize(scaled, hint) { ocr ->
                    if (generation.get() != gen) {
                        scaled.recycle()
                        return@recognize
                    }
                    if (ocr !is OcrOutcome.Success) {
                        scaled.recycle()
                        finishRun(gen)
                        val msg = (ocr as? OcrOutcome.Failure)?.message ?: "OCR 失败"
                        TranslationStore.updateSummary(msg)
                        return@recognize
                    }
                    val blocks = ocr.result.blocks
                        .filter { it.text.isNotBlank() && it.boundingBox.width() > 10 && it.boundingBox.height() > 8 }
                        .take(60)
                    Log.i("ScreenLensV2", "pipeline_ocr_ok blocks=${blocks.size} ${ocr.result.latencyMs}ms")
                    if (blocks.isEmpty()) {
                        scaled.recycle()
                        finishRun(gen)
                        TranslationStore.updateSummary("未识别到文字")
                        return@recognize
                    }

                    worker.execute {
                        if (generation.get() != gen) {
                            scaled.recycle()
                            return@execute
                        }
                        val route = LanguageRouter.route(blocks)
                        BlockTranslationService.translate(
                            context = this,
                            blocks = blocks.map { it.text },
                            sourceLanguage = route.sourceLanguage,
                            targetLanguage = route.targetLanguage,
                            onProgress = { partial ->
                                if (generation.get() != gen || lastFinalGen == gen ||
                                    InPlaceOverlayController.clearEpoch != epoch
                                ) return@translate
                                renderPatches(scaled, blocks, partial, gen, epoch, capturedPkg, capturedWin, capturedWinId, false, totalStart, "")
                            },
                            isCancelled = {
                                generation.get() != gen || InPlaceOverlayController.clearEpoch != epoch
                            },
                        ) { outcome ->
                            finishRun(gen)
                            if (generation.get() != gen || InPlaceOverlayController.clearEpoch != epoch) {
                                scaled.recycle()
                                return@translate
                            }
                            when (outcome) {
                                is BlockTranslationOutcome.Success -> {
                                    Log.i("ScreenLensV2", "pipeline_translate_ok engine=${outcome.engineLabel} ${outcome.latencyMs}ms hits=${outcome.cacheHits}")
                                    val label = "${outcome.engineLabel} · 译文 ${outcome.latencyMs}ms · 缓存命中 ${outcome.cacheHits}"
                                    renderPatches(scaled, blocks, outcome.translations, gen, epoch, capturedPkg, capturedWin, capturedWinId, true, totalStart, label)
                                }
                                is BlockTranslationOutcome.Failure -> {
                                    Log.w("ScreenLensV2", "pipeline_translate_fail ${outcome.message}")
                                    scaled.recycle()
                                    TranslationStore.updateSummary(outcome.message)
                                    Toast.makeText(this, outcome.message, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun renderPatches(
        bitmap: Bitmap,
        blocks: List<OcrBlock>,
        translations: List<String>,
        gen: Long,
        epoch: Long,
        capturedPkg: String?,
        capturedWin: String?,
        capturedWinId: Int,
        isFinal: Boolean,
        totalStart: Long,
        engineLabel: String,
    ) {
        if (generation.get() != gen || InPlaceOverlayController.clearEpoch != epoch) {
            if (isFinal && !bitmap.isRecycled) bitmap.recycle()
            return
        }
        if (!isFinal && lastFinalGen == gen) return

        val curPkg = CaptureAccessibilityService.lastForegroundPackage
        if (capturedPkg != null && curPkg != null && curPkg != capturedPkg) {
            if (isFinal && !bitmap.isRecycled) bitmap.recycle()
            return
        }

        val overlay = InPlaceOverlayHolder.get(this)
        val build = {
            if (generation.get() != gen ||
                InPlaceOverlayController.clearEpoch != epoch ||
                (!isFinal && lastFinalGen == gen)
            ) {
                if (isFinal && !bitmap.isRecycled) bitmap.recycle()
            } else {
                val m = resources.displayMetrics
                val mapping = OverlayMapping(
                    bitmap.width, bitmap.height, m.widthPixels, m.heightPixels,
                    overlay.viewOriginX, overlay.viewOriginY, overlay.viewWidth, overlay.viewHeight,
                )
                val patches = ArrayList<TextPatch>(blocks.size)
                for (i in blocks.indices) {
                    val text = translations.getOrNull(i)?.trim().orEmpty()
                    if (text.isEmpty()) continue
                    val box = blocks[i].boundingBox
                    val vr = mapping.toView(box) ?: continue
                    if (vr.width() < 18f || vr.height() < 14f) continue
                    val px = (vr.width() * 0.25f).coerceAtLeast(14f)
                    val py = (vr.height() * 0.24f).coerceAtLeast(12f)
                    patches.add(
                        TextPatch(
                            left = (vr.left - px).coerceAtLeast(0f),
                            top = (vr.top - py).coerceAtLeast(0f),
                            right = (vr.right + px).coerceAtMost(overlay.viewWidth.toFloat()),
                            bottom = (vr.bottom + py).coerceAtMost(overlay.viewHeight.toFloat()),
                            text = text,
                            backgroundArgb = PatchColorSampler.sample(bitmap, box),
                            maxTextSizePx = (vr.height() / blocks[i].lineCount.coerceAtLeast(1).toFloat()) * 0.78f,
                        ),
                    )
                }
                if (patches.isNotEmpty() &&
                    generation.get() == gen &&
                    InPlaceOverlayController.clearEpoch == epoch &&
                    (isFinal || lastFinalGen != gen)
                ) {
                    if (isFinal) lastFinalGen = gen
                    InPlaceOverlayController.markShownFor(capturedPkg, capturedWin, capturedWinId)
                    overlay.show(patches)
                    if (isFinal) {
                        val total = System.currentTimeMillis() - totalStart
                        Log.i("ScreenLensV2", "pipeline_rendered patches=${patches.size} total_ms=$total $engineLabel")
                        TranslationStore.updateSummary("${patches.size} 块 · 总计 ${total}ms · $engineLabel")
                    }
                } else if (isFinal) {
                    overlay.hide()
                }
                if (isFinal && !bitmap.isRecycled) bitmap.recycle()
            }
        }

        if (overlay.hasCachedGeometry) {
            build()
        } else {
            overlay.ensureWindow { worker.execute { build() } }
        }
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        worker.shutdownNow()
        InPlaceOverlayController.clear()
        InPlaceOverlayHolder.destroy()
        overlayManager.hide()
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(R.drawable.ic_screenlens)
            .setColor(0xFF3BE0CE.toInt())
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        @Volatile var isRunning = false
            private set
        private const val CHANNEL_ID = "screenlens_v2"
        private const val NOTIF_ID = 2
        const val ACTION_STOP = "com.screenlens.v2.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
