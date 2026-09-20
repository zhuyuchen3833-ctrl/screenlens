package com.screenlens.service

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
import com.screenlens.MainActivity
import com.screenlens.R
import com.screenlens.capture.CaptureFailure
import com.screenlens.capture.CaptureOutcome
import com.screenlens.capture.CaptureSourceSelector
import com.screenlens.capture.CaptureStore
import com.screenlens.diagnostics.LongPressRecorder
import com.screenlens.ocr.ImageOps
import com.screenlens.ocr.OcrEngineSelector
import com.screenlens.ocr.OcrFailure
import com.screenlens.ocr.OcrOutcome
import com.screenlens.ocr.OcrStore
import com.screenlens.overlay.InPlaceOverlayHolder
import com.screenlens.overlay.OverlayManager
import com.screenlens.overlay.OverlayMapping
import com.screenlens.overlay.PatchColorSampler
import com.screenlens.overlay.TextPatch
import com.screenlens.realtime.RealtimeController
import com.screenlens.settings.TriggerModeStore
import com.screenlens.translate.BlockTranslationOutcome
import com.screenlens.translate.BlockTranslationService
import com.screenlens.translate.LanguageRouter
import com.screenlens.translate.TranslationStore

/**
 * Foreground service that keeps the trigger bubble alive while the user is inside other apps.
 *
 * The brief requires a persistent notification for anything that must survive in the background,
 * so this service always calls startForeground before drawing anything.
 */
class OverlayService : Service() {

    private lateinit var overlayManager: OverlayManager
    private var realtimeController: RealtimeController? = null

    override fun onCreate() {
        super.onCreate()
        overlayManager = OverlayManager(this)
        isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_TRANSLATE_INPLACE) {
            startForeground(NOTIFICATION_ID, buildNotification())
            runInPlaceTranslation()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_CLEAR_INPLACE) {
            InPlaceOverlayHolder.clear()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_START_REALTIME) {
            startForeground(NOTIFICATION_ID, buildNotification())
            startRealtime()
            return START_STICKY
        }

        if (intent?.action == ACTION_STOP_REALTIME) {
            stopRealtime("stopped by the user")
            stopSelf()
            return START_NOT_STICKY
        }

        // Debug-build path only (reached via OverlayService.captureNow). Runs one capture + OCR
        // through exactly the same code the bubble long-press uses.
        if (intent?.action == ACTION_CAPTURE_NOW) {
            startForeground(NOTIFICATION_ID, buildNotification())
            performCapture()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())

        if (!overlayManager.isBubbleVisible) {
            try {
                overlayManager.addBubble { onBubbleLongPress() }
            } catch (e: Exception) {
                // Explicit failure rather than a silently missing bubble.
                Log.e(TAG, "overlay_bubble_failed: " + e.message, e)
                Toast.makeText(this, "Overlay permission is required", Toast.LENGTH_LONG).show()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun onBubbleLongPress() {
        // Two independent records, because this ROM drops app-level logcat (see LongPressRecorder).
        Log.i(TAG, "bubble_long_press")
        LongPressRecorder.record(this, "bubble_long_press")

        // The card is the fallback; replacing the text in place is opt-in. Brief 4.6 asks for exactly
        // that arrangement, and the card is what gets used whenever the flag is off.
        if (TriggerModeStore.inPlaceEnabled) {
            runInPlaceTranslation()
        } else {
            performCapture()
        }
    }

    /**
     * M3: run one capture through the selected CaptureSource and publish the outcome.
     *
     * The result is deliberately not yet drawn as an overlay card - that arrives with translation
     * in M6. Publishing to CaptureStore is what makes "is this really the current screen, and not a
     * stale or black frame" checkable in the app.
     */
    private fun performCapture() {
        val selection = CaptureSourceSelector.select(this)
        val source = selection.source
        if (source == null) {
            finishCapture(
                CaptureOutcome.Failure(
                    CaptureFailure.UNAVAILABLE,
                    selection.unavailableReason ?: "No capture source is available.",
                ),
            )
            return
        }

        source.capture { raw -> finishCapture(postProcess(raw)) }
    }

    /**
     * The single exit point for a capture attempt: every outcome is published, recorded and
     * announced.
     *
     * This exists because an earlier version returned early in the "no source available" case and
     * skipped the record entirely, so the acceptance log showed a long-press with no result and
     * the failure was invisible. That gap cost real debugging time; routing every path through one
     * function is what makes it impossible to reintroduce.
     */
    private fun finishCapture(outcome: CaptureOutcome) {
        CaptureStore.publish(outcome, this)
        LongPressRecorder.record(this, describeForLog(outcome))
        announce(outcome)
        if (outcome is CaptureOutcome.Success) runOcr(outcome.bitmap)
    }

    /**
     * M4: recognise text on the frame that was just captured.
     *
     * The bitmap belongs to CaptureStore and is deliberately never recycled, so it remains valid
     * for the whole asynchronous recognition - ML Kit does not copy it up front.
     */
    private fun runOcr(bitmap: Bitmap) {
        val selection = OcrEngineSelector.select()
        val engine = selection.engine
        if (engine == null) {
            val failure = OcrOutcome.Failure(
                OcrFailure.UNAVAILABLE,
                selection.unavailableReason ?: "No OCR engine is available.",
            )
            OcrStore.publish(failure)
            LongPressRecorder.record(this, describeOcrForLog(failure))
            return
        }

        engine.recognize(bitmap) { outcome ->
            OcrStore.publish(outcome)
            LongPressRecorder.record(this, describeOcrForLog(outcome))
        }
    }

    private fun describeOcrForLog(outcome: OcrOutcome): String = when (outcome) {
        is OcrOutcome.Success ->
            "ocr_ok blocks=" + outcome.result.blocks.size.toString() +
                " engine=" + outcome.result.engineId +
                " " + outcome.result.latencyMs.toString() + "ms"
        is OcrOutcome.Failure -> "ocr_failed " + outcome.reason.name
    }

    /** Self-contained log line, so the acceptance log alone identifies what happened. */
    private fun describeForLog(outcome: CaptureOutcome): String = when (outcome) {
        is CaptureOutcome.Success ->
            "capture_ok " + outcome.width.toString() + "x" + outcome.height.toString() +
                " src=" + outcome.sourceId + " " + outcome.latencyMs.toString() + "ms"
        is CaptureOutcome.Failure -> "capture_failed " + outcome.reason.name
    }

    private fun postProcess(raw: CaptureOutcome): CaptureOutcome {
        if (raw !is CaptureOutcome.Success) return raw

        val scaled = ImageOps.downscale(raw.bitmap)
        if (ImageOps.isBlankFrame(scaled)) {
            scaled.recycle()
            return CaptureOutcome.Failure(
                CaptureFailure.SECURE_WINDOW,
                "The captured frame is completely black. Apps that set FLAG_SECURE - banking, " +
                    "payment flows and DRM video - cannot be captured by any non-root app.",
            )
        }
        return raw.copy(bitmap = scaled)
    }

    private fun announce(outcome: CaptureOutcome) {
        val message = when (outcome) {
            is CaptureOutcome.Success ->
                outcome.width.toString() + " x " + outcome.height.toString() + " px from " +
                    outcome.sourceId + " in " + outcome.latencyMs.toString() + " ms"
            is CaptureOutcome.Failure -> outcome.message
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    /** The two modes are exclusive: real-time removes the bubble, and vice versa. */
    private fun startRealtime() {
        overlayManager.removeBubble()
        val controller = realtimeController ?: RealtimeController(
            context = this,
            captureSourceProvider = { CaptureSourceSelector.select(this).source },
            ocrEngineProvider = { OcrEngineSelector.select().engine },
            onResult = { result ->
                OcrStore.publish(OcrOutcome.Success(result))
                LongPressRecorder.record(
                    this,
                    "realtime_ocr blocks=" + result.blocks.size.toString() +
                        " " + result.latencyMs.toString() + "ms",
                )
            },
        ).also { realtimeController = it }

        if (!controller.isRunning) {
            controller.start(TriggerModeStore.intervalMs)
            TriggerModeStore.realtimeRunning = true
            updateNotification()
        }
    }

    private fun stopRealtime(note: String) {
        realtimeController?.stop(note)
        TriggerModeStore.realtimeRunning = false
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    /**
     * The in-place pipeline: capture once, recognise, translate block by block, then replace the
     * original text where it was.
     *
     * It deliberately reuses the same capture and OCR path as the manual trigger, so the engine
     * badge and the failure reasons stay consistent between the two features. Every exit records an
     * `inplace_*` line, because on this device logcat is not available to explain a silent nothing.
     */
    private fun runInPlaceTranslation() {
        val selection = CaptureSourceSelector.select(this)
        val source = selection.source
        if (source == null) {
            LongPressRecorder.record(this, "inplace_no_capture_source")
            return
        }

        source.capture { raw ->
            if (raw !is CaptureOutcome.Success) {
                LongPressRecorder.record(this, "inplace_capture_failed")
                return@capture
            }
            // Saved here as well as in the card path. Without this the one path that was being
            // diagnosed could not produce the evidence needed to diagnose it.
            com.screenlens.capture.CaptureStore.publish(raw, this)

            val scaled = ImageOps.downscale(raw.bitmap)
            if (ImageOps.isBlankFrame(scaled)) {
                LongPressRecorder.record(this, "inplace_blank_frame")
                return@capture
            }

            val engine = OcrEngineSelector.select().engine
            if (engine == null) {
                LongPressRecorder.record(this, "inplace_no_ocr_engine")
                return@capture
            }

            // The direction is already resolved by this point, so the engine is told which language
            // to expect rather than made to guess it.
            val hint = LanguageRouter.effectiveDirection().sourceLanguage
            engine.recognize(scaled, hint) { ocr ->
                if (ocr !is OcrOutcome.Success) {
                    LongPressRecorder.record(this, "inplace_ocr_failed")
                    return@recognize
                }

                val blocks = ocr.result.blocks
                    .filter {
                        it.text.isNotBlank() &&
                            it.boundingBox.width() > MIN_SOURCE_BOX_WIDTH &&
                            it.boundingBox.height() > MIN_SOURCE_BOX_HEIGHT
                    }
                    .take(MAX_INPLACE_BLOCKS)

                if (blocks.isEmpty()) {
                    LongPressRecorder.record(this, "inplace_no_blocks")
                    return@recognize
                }

                LongPressRecorder.record(
                    this,
                    "inplace_blocks=" + blocks.size.toString(),
                )

                // The direction is worked out from the screen itself, because a hand-picked one is
                // silently wrong the moment the screen changes language.
                val route = LanguageRouter.route(blocks)
                if (LanguageRouter.isAlreadyInTarget(route)) {
                    // Drawing the input back over itself would look like the translation worked.
                    LongPressRecorder.record(
                        this,
                        "inplace_skipped already_in_target=" + route.targetLanguage,
                    )
                    return@recognize
                }
                LongPressRecorder.record(
                    this,
                    "inplace_route " + route.sourceLanguage + "->" + route.targetLanguage +
                        (route.detection?.let { " (" + it.evidence + ")" } ?: " (undetected)"),
                )

                // Dispatched rather than called directly: which engine runs is the user's choice, and
                // the two need completely different request strategies.
                BlockTranslationService.translate(
                    context = this,
                    blocks = blocks.map { it.text },
                    sourceLanguage = route.sourceLanguage,
                    targetLanguage = route.targetLanguage,
                ) { outcome ->
                    when (outcome) {
                        is BlockTranslationOutcome.Success ->
                            renderInPlace(scaled, blocks, outcome.translations, outcome.latencyMs)
                        is BlockTranslationOutcome.Failure ->
                            // The message matters: without it a failure is just a category, and a
                            // network-looking reason can hide anything from DNS to a JSON error.
                            LongPressRecorder.record(
                                this,
                                "inplace_translate_failed " + outcome.reason.name + " :: " +
                                    outcome.message.replace('\n', ' ').take(220),
                            )
                    }
                }
            }
        }
    }

    private fun renderInPlace(
        bitmap: Bitmap,
        blocks: List<com.screenlens.ocr.OcrBlock>,
        translations: List<String>,
        latencyMs: Long,
    ) {
        val overlay = InPlaceOverlayHolder.get(this)
        overlay.ensureWindow {
            val metrics = resources.displayMetrics
            val mapping = OverlayMapping(
                captureWidth = bitmap.width,
                captureHeight = bitmap.height,
                displayWidth = metrics.widthPixels,
                displayHeight = metrics.heightPixels,
                viewOriginX = overlay.lastViewOriginX,
                viewOriginY = overlay.lastViewOriginY,
                viewWidth = overlay.lastViewWidth,
                viewHeight = overlay.lastViewHeight,
            )

            val patches = ArrayList<TextPatch>()
            val patchSources = ArrayList<Pair<TextPatch, android.graphics.Rect>>()
            var skippedTooSmall = 0
            var skippedOffscreen = 0

            blocks.forEachIndexed { index, block ->
                val translated = translations.getOrNull(index)?.trim().orEmpty()
                if (translated.isEmpty()) return@forEachIndexed

                val viewRect = mapping.toView(block.boundingBox)
                if (viewRect == null) {
                    skippedOffscreen++
                    return@forEachIndexed
                }
                if (viewRect.width() < MIN_PATCH_WIDTH_PX || viewRect.height() < MIN_PATCH_HEIGHT_PX) {
                    skippedTooSmall++
                    return@forEachIndexed
                }

                // Grow the patch beyond the recognised box. ML Kit's boxes hug the glyphs, so a
                // patch drawn exactly on the box leaves slivers of the original text showing at the
                // edges, which reads as the replacement having failed. The padding is a fraction of
                // the box with a floor, clamped so a patch can never spill off the view.
                val padX = (viewRect.width() * PATCH_PADDING_FRACTION)
                    .coerceAtLeast(PATCH_PADDING_MIN_PX)
                val padY = (viewRect.height() * PATCH_PADDING_FRACTION)
                    .coerceAtLeast(PATCH_PADDING_MIN_PX)
                val paddedLeft = (viewRect.left - padX).coerceAtLeast(0f)
                val paddedTop = (viewRect.top - padY).coerceAtLeast(0f)
                val paddedRight = (viewRect.right + padX)
                    .coerceAtMost(overlay.lastViewWidth.toFloat())
                val paddedBottom = (viewRect.bottom + padY)
                    .coerceAtMost(overlay.lastViewHeight.toFloat())

                val patch = TextPatch(
                        left = paddedLeft,
                        top = paddedTop,
                        right = paddedRight,
                        bottom = paddedBottom,
                        text = translated,
                        backgroundArgb = PatchColorSampler.sample(bitmap, block.boundingBox),
                        // Start the search from roughly the original glyph height so a translation
                        // that fits comes out the same size as the text it replaces.
                        // Estimate the original glyph size from the block, not from its total
                        // height: a three-line paragraph would otherwise suggest a glyph as tall as
                        // the whole paragraph.
                        maxTextSizePx = (viewRect.height() /
                            block.lineCount.coerceAtLeast(1).toFloat()) * ORIGINAL_TEXT_RATIO,
                        sourceLineCount = block.lineCount,
                )
                patches.add(patch)
                patchSources.add(patch to block.boundingBox)
            }

            if (patches.isEmpty()) {
                LongPressRecorder.record(
                    this,
                    "inplace_no_patches too_small=" + skippedTooSmall.toString() +
                        " offscreen=" + skippedOffscreen.toString(),
                )
                return@ensureWindow
            }

            // Sample the geometry and colour of a few patches, so "the patch is in the wrong place"
            // and "the patch is transparent" can be told apart from evidence rather than by squinting
            // at a screenshot. Paired with its own source box rather than looked up by index: blocks get dropped, so a
            // patch at position 4 is not necessarily block 4, and the mismatch made earlier
            // diagnostics read as a broken mapping when they were only a broken log line.
            patchSources.take(6).forEachIndexed { index, (patch, source) ->
                LongPressRecorder.record(
                    this,
                    "patch[" + index.toString() + "] capture=" +
                        source.toShortString() +
                        " view=" + patch.left.toInt().toString() + "," +
                        patch.top.toInt().toString() + "," +
                        patch.right.toInt().toString() + "," +
                        patch.bottom.toInt().toString() +
                        " argb=" + Integer.toHexString(patch.backgroundArgb) +
                        " text=" + patch.text.take(24).replace("\n", " "),
                )
            }

            // Record which app this was drawn over, so it can be removed the moment that changes.
            com.screenlens.overlay.InPlaceOverlayController.markShownFor(
                this,
                ScreenLensAccessibilityService.lastForegroundPackage,
                ScreenLensAccessibilityService.lastWindowClass,
            )

            overlay.show(patches)
            LongPressRecorder.record(
                this,
                "inplace_shown patches=" + patches.size.toString() +
                    " too_small=" + skippedTooSmall.toString() +
                    " offscreen=" + skippedOffscreen.toString() +
                    " translate=" + latencyMs.toString() + "ms engine=" +
                        TranslationStore.engineChoice.name,
            )
        }
    }

    override fun onDestroy() {
        stopRealtime("service destroyed")
        com.screenlens.overlay.InPlaceOverlayController.clear(this, "service destroyed")
        overlayManager.removeBubble()
        isRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val text = if (TriggerModeStore.realtimeRunning) {
            getString(R.string.notif_text_realtime)
        } else {
            getString(R.string.notif_text)
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_screenlens)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        /**
         * Whether the service is alive, so the UI can show the bubble as running instead of offering
         * a start button that would do nothing. Observable state rather than a polled flag.
         */
        val isRunning = androidx.compose.runtime.mutableStateOf(false)

        /** Blocks smaller than this in the capture are almost always icons, not text worth replacing. */
        private const val MIN_SOURCE_BOX_WIDTH = 12
        private const val MIN_SOURCE_BOX_HEIGHT = 8

        /** Beyond this the screen is a wall of patches; the result card is the better answer. */
        private const val MAX_INPLACE_BLOCKS = 60

        private const val MIN_PATCH_WIDTH_PX = 18f
        private const val MIN_PATCH_HEIGHT_PX = 14f

        /** A line box is taller than its glyphs; this approximates the glyph height within it. */
        private const val ORIGINAL_TEXT_RATIO = 0.75f

        /**
         * How far a patch grows past the recognised box, so no sliver of the original survives.
         *
         * Raised from 10% after Japanese still showed through: ML Kit's boxes hug CJK glyphs more
         * tightly than Latin ones, and a Japanese box three characters wide left about as much of the
         * original visible as it covered. The floor matters more than the fraction for short blocks,
         * which is most of a screen.
         */
        private const val PATCH_PADDING_FRACTION = 0.22f
        private const val PATCH_PADDING_MIN_PX = 10f

        private const val TAG = "ScreenLens"
        private const val CHANNEL_ID = "screenlens_overlay"
        private const val NOTIFICATION_ID = 1

        const val ACTION_STOP = "com.screenlens.action.STOP_OVERLAY"
        const val ACTION_CAPTURE_NOW = "com.screenlens.action.CAPTURE_NOW"
        const val ACTION_TRANSLATE_INPLACE = "com.screenlens.action.TRANSLATE_INPLACE"
        const val ACTION_CLEAR_INPLACE = "com.screenlens.action.CLEAR_INPLACE"
        const val ACTION_START_REALTIME = "com.screenlens.action.START_REALTIME"
        const val ACTION_STOP_REALTIME = "com.screenlens.action.STOP_REALTIME"

        fun startRealtime(context: Context) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(ACTION_START_REALTIME),
            )
        }

        fun stopRealtime(context: Context) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(ACTION_STOP_REALTIME),
            )
        }

        /** Used by the debug entry point so a capture does not require touching the bubble. */
        fun translateInPlace(context: Context) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(ACTION_TRANSLATE_INPLACE),
            )
        }

        fun clearInPlace(context: Context) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(ACTION_CLEAR_INPLACE),
            )
        }

        fun captureNow(context: Context) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(ACTION_CAPTURE_NOW),
            )
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
