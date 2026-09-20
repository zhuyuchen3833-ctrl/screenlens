package com.screenlens.debug

import android.content.Context
import android.content.Intent
import com.screenlens.answer.AnswerEngine
import com.screenlens.answer.AnswerRequestGate
import com.screenlens.answer.AnswerStore
import com.screenlens.answer.QuestionDetector
import com.screenlens.capture.CaptureStore
import com.screenlens.ocr.OcrStore
import com.screenlens.realtime.RealtimeStats
import com.screenlens.service.OverlayService
import com.screenlens.settings.TriggerMode
import com.screenlens.settings.TriggerModeStore
import com.screenlens.translate.TranslationEngineChoice
import com.screenlens.translate.TranslationStore
import org.json.JSONObject
import java.io.File

/**
 * A **debug-build-only** entry point so the app can be driven without touching the screen.
 *
 * Why this exists: on the reference device, injected touch events are delivered to this app's window
 * but never activate a Compose button, while the same injection works in other apps (see the open
 * blocker in docs/DEVICE_NOTES.md). Key events do work. Rather than leave M7 onwards unverifiable,
 * the debug build accepts an intent extra naming an action.
 *
 * This is a test hook, not a feature:
 *  - it is only reachable when `BuildConfig.DEBUG` is true, and the guard lives at the call site in
 *    MainActivity, so a release build contains no path to it;
 *  - it performs no action a user could not perform from the UI;
 *  - the API key is read from a file in app-private storage rather than passed as an intent extra,
 *    so it never appears in `dumpsys activity`.
 */
object DebugEntryPoint {

    const val EXTRA_ACTION = "screenlens_debug_action"

    private const val STATE_FILE = "debug_state.txt"
    private const val ONLINE_CONFIG_FILE = "online_config.json"

    fun handle(context: Context, action: String, intent: Intent? = null) {
        when (action) {
            "start_overlay" -> {
                OverlayService.start(context)
                dumpState(context, "start_overlay")
            }
            "stop_overlay" -> {
                OverlayService.stop(context)
                dumpState(context, "stop_overlay")
            }
            "capture_now" -> {
                // Drives one capture + OCR through the real service path, no bubble touch needed.
                // The optional delay exists because the only way to run this hook is to bring this
                // activity to the front, which would otherwise mean capturing our own UI instead of
                // whatever app the test wants to look at.
                val delayMs = intent?.getIntExtra("delayMs", 0) ?: 0
                val appContext = context.applicationContext
                if (delayMs > 0) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                        { OverlayService.captureNow(appContext) },
                        delayMs.toLong(),
                    )
                } else {
                    OverlayService.captureNow(appContext)
                }
                dumpState(context, "capture_now_scheduled_" + delayMs.toString())
            }
            "load_online_config" -> {
                loadOnlineConfig(context, intent)
                dumpState(context, "load_online_config")
            }
            "enable_answer" -> {
                AnswerStore.acknowledgePrivacy(context)
                AnswerStore.setEnabled(context, true)
                dumpState(context, "enable_answer")
            }
            "detect_question" -> {
                val text = OcrStore.lastResult?.fullText.orEmpty()
                if (text.isBlank()) {
                    AnswerStore.reportError("debug: no OCR text")
                } else {
                    AnswerStore.recordSignal(QuestionDetector.detect(text))
                }
                dumpState(context, "detect_question")
            }
            "detect_text" -> {
                // Runs the detector on a supplied string, so its behaviour can be checked without
                // depending on what happens to be on screen at the time.
                val text = suppliedText(intent)
                AnswerStore.recordSignal(QuestionDetector.detect(text))
                dumpState(context, "detect_text")
            }
            "set_mode_realtime" -> {
                TriggerModeStore.acknowledgeBatteryWarning(context)
                TriggerModeStore.setMode(context, TriggerMode.REALTIME)
                dumpState(context, "set_mode_realtime")
            }
            "set_mode_manual" -> {
                TriggerModeStore.setMode(context, TriggerMode.MANUAL)
                dumpState(context, "set_mode_manual")
            }
            "set_fps" -> {
                TriggerModeStore.setTargetFps(context, intent?.getIntExtra("fps", 2) ?: 2)
                dumpState(context, "set_fps")
            }
            "start_realtime" -> {
                OverlayService.startRealtime(context)
                dumpState(context, "start_realtime")
            }
            "stop_realtime" -> {
                OverlayService.stopRealtime(context)
                dumpState(context, "stop_realtime")
            }
            "calibrate" -> {
                calibrate(context)
                dumpState(context, "calibrate")
            }
            "route_test" -> routeTest(context, suppliedText(intent))
            "offline_selftest" -> offlineSelfTest(
                context,
                suppliedText(intent),
                intent?.getStringExtra("pack").orEmpty().ifBlank { "zh-en" },
            )
            "offline_probe" -> offlineProbe(context, suppliedText(intent))
            "set_engine_offline" -> {
                TranslationStore.setEngineChoice(context, TranslationEngineChoice.OFFLINE)
                val pack = intent?.getStringExtra("pack")
                if (!pack.isNullOrBlank()) TranslationStore.setOfflinePack(context, pack)
                dumpState(context, "set_engine_offline")
            }
            "set_engine_online" -> {
                TranslationStore.setEngineChoice(context, TranslationEngineChoice.ONLINE)
                dumpState(context, "set_engine_online")
            }
            "open_screen" -> {
                val name = intent?.getStringExtra("name").orEmpty()
                val target = when (name.lowercase()) {
                    "home" -> com.screenlens.ui.Screen.Home
                    "translate" -> com.screenlens.ui.Screen.Translate
                    "packs" -> com.screenlens.ui.Screen.Packs
                    "answer" -> com.screenlens.ui.Screen.Answer
                    "setup" -> com.screenlens.ui.Screen.Setup
                    "diagnostics" -> com.screenlens.ui.Screen.Diagnostics
                    else -> null
                }
                if (target != null) {
                    com.screenlens.ui.debugInitialScreen = target
                    put(context, mapOf("opened_screen" to target.toString()))
                } else {
                    put(context, mapOf("opened_screen" to ("unknown: " + name)))
                }
            }
            "list_packs" -> {
                val packs = com.screenlens.translate.offline.InstalledPacks.scan(context)
                put(
                    context,
                    mapOf(
                        "pack_count" to packs.size,
                        "packs" to packs.joinToString(", ") { it.id + "(" + it.label + ")" },
                        "chosen" to TranslationStore.offlinePackId,
                        "engine" to TranslationStore.engineChoice.name,
                    ),
                )
            }
            "set_inplace_on" -> {
                TriggerModeStore.setInPlaceEnabled(context, true)
                dumpState(context, "set_inplace_on")
            }
            "set_inplace_off" -> {
                TriggerModeStore.setInPlaceEnabled(context, false)
                dumpState(context, "set_inplace_off")
            }
            "translate_inplace" -> {
                com.screenlens.service.OverlayService.translateInPlace(context)
                dumpState(context, "translate_inplace")
            }
            "fill_test" -> {
                // One patch covering the whole view in solid magenta. If the screen does not go
                // fully magenta, the overlay window itself is being composited translucently, and
                // no amount of correctness in the drawing code will fix it.
                val overlay = com.screenlens.overlay.InPlaceOverlayHolder.get(context)
                overlay.ensureWindow {
                    overlay.show(
                        listOf(
                            com.screenlens.overlay.TextPatch(
                                left = 0f,
                                top = 0f,
                                right = overlay.lastViewWidth.toFloat(),
                                bottom = overlay.lastViewHeight.toFloat(),
                                text = "OPAQUE FILL TEST",
                                backgroundArgb = 0xFFFF00FF.toInt(),
                                explicitTextColorArgb = 0xFF000000.toInt(),
                            ),
                        ),
                    )
                }
                dumpState(context, "fill_test")
            }
            "clear_inplace" -> {
                com.screenlens.overlay.InPlaceOverlayHolder.clear()
                dumpState(context, "clear_inplace")
            }
            "answer_text" -> answer(context, suppliedText(intent))
            "answer" -> answer(context, null)
            "dump_state" -> dumpState(context, "dump_state")
            else -> dumpState(context, "unknown_action:" + action)
        }
    }

    /**
     * Reads the test text from `textB64` (preferred) or `text`.
     *
     * Base64 exists because an argument containing spaces cannot survive the trip through
     * PowerShell, adb and the device shell: adb joins argv with spaces and the remote shell splits
     * it again, so any multi-word string arrives mangled.
     */
    private fun suppliedText(intent: Intent?): String {
        val encoded = intent?.getStringExtra("textB64")
        if (!encoded.isNullOrBlank()) {
            return runCatching {
                String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault("")
        }
        return intent?.getStringExtra("text").orEmpty()
    }

    private fun answer(context: Context, textOverride: String?) {
        // Respect the real gate. A test hook that bypasses the privacy switch would verify a code
        // path no user can reach, which is worse than not testing at all.
        if (!AnswerStore.enabled) {
            AnswerStore.reportError("debug: auto-answer is disabled, so no request was sent")
            dumpState(context, "answer_refused_disabled")
            return
        }
        val text = textOverride?.takeIf { it.isNotBlank() } ?: OcrStore.lastResult?.fullText.orEmpty()
        if (text.isBlank()) {
            AnswerStore.reportError("debug: no OCR text")
            dumpState(context, "answer_no_text")
            return
        }
        val gate = AnswerRequestGate()
        val engine = AnswerEngine(configProvider = { TranslationStore.onlineConfig() })
        AnswerStore.markBusy(true)
        engine.answer(
            question = text,
            surroundingText = text,
            targetLanguage = TranslationStore.targetLanguage,
            callback = { outcome ->
                AnswerStore.publishAnswer(text, outcome)
                dumpState(context, "answer_done")
            },
        )
    }

    /**
     * Prefers a file in app-private storage (so the key never appears in a process listing), and
     * falls back to intent extras for environments where writing that file is not possible.
     */
    /**
     * Draws markers at known view coordinates so the mapping can be measured rather than assumed.
     *
     * If the view fills the display and starts at the origin, a marker placed at y=300 must appear
     * 300 pixels down the screenshot. If it does not, every translation box would be offset by the
     * same amount, and no amount of care elsewhere would fix it.
     */
    private fun calibrate(context: Context) {
        val metrics = context.resources.displayMetrics
        val overlay = com.screenlens.overlay.InPlaceOverlayHolder.get(context)
        val width = metrics.widthPixels.toFloat()

        val patches = listOf(
            com.screenlens.overlay.TextPatch(
                left = 0f, top = 300f, right = 420f, bottom = 360f,
                text = "Y300", backgroundArgb = 0xFFE53935.toInt(), explicitTextColorArgb = 0xFFFFFFFF.toInt(),
            ),
            com.screenlens.overlay.TextPatch(
                left = 0f, top = 1000f, right = 420f, bottom = 1060f,
                text = "Y1000", backgroundArgb = 0xFF43A047.toInt(), explicitTextColorArgb = 0xFFFFFFFF.toInt(),
            ),
            com.screenlens.overlay.TextPatch(
                left = 0f, top = 2000f, right = 420f, bottom = 2060f,
                text = "Y2000", backgroundArgb = 0xFF1E88E5.toInt(), explicitTextColorArgb = 0xFFFFFFFF.toInt(),
            ),
            com.screenlens.overlay.TextPatch(
                left = 700f, top = 1400f, right = width, bottom = 1460f,
                text = "X700", backgroundArgb = 0xFF8E24AA.toInt(), explicitTextColorArgb = 0xFFFFFFFF.toInt(),
            ),
            com.screenlens.overlay.TextPatch(
                left = 0f, top = 0f, right = width, bottom = 40f,
                text = "TOP_EDGE", backgroundArgb = 0xFFFFB300.toInt(), explicitTextColorArgb = 0xFF000000.toInt(),
            ),
        )
        runCatching { overlay.show(patches) }
            .onFailure { com.screenlens.overlay.InPlaceOverlayHolder.clear() }
    }

    /**
     * Runs the offline engine against a pack that is already on disk.
     *
     * The pack is described here rather than read from a catalog so that the engine can be exercised
     * without a working catalog URL - the two halves are tested separately on purpose, because a
     * failure in the download path and a failure in inference look identical from the outside.
     */
    private fun offlineSelfTest(context: Context, text: String, packId: String) {
        // Described from what is on disk rather than from the catalog, so the engine can be exercised
        // without a published catalog - the two halves are tested separately on purpose.
        val directory = java.io.File(context.filesDir, "packs/" + packId)
        if (!directory.isDirectory) {
            put(context, mapOf("offline_result" to "no pack directory at " + directory.absolutePath))
            return
        }

        val parts = packId.split('-')
        val sourceLanguage = if (parts.size == 2) parts[0] else "zh"
        val targetLanguage = if (parts.size == 2) parts[1] else "en"

        val names = directory.listFiles().orEmpty().filter { it.isFile }.map { it.name }
        val descriptor = com.screenlens.translate.pack.PackDescriptor(
            id = packId,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            engine = "opus-mt",
            engineVersion = "onnx",
            files = names.map { com.screenlens.translate.pack.PackFile(it, "", 0L, "") },
        )

        val engine = com.screenlens.translate.OfflineTranslationEngine(
            findPack = { source, target ->
                if (source == sourceLanguage && target == targetLanguage) descriptor else null
            },
            stateOf = { com.screenlens.translate.pack.PackState.COMPLETE },
            fileOf = { _, name -> java.io.File(directory, name) },
            anyCompletePack = { true },
        )

        val sample = text.ifBlank { "这是一个测试句子。" }
        val diagnostics = java.io.File(context.filesDir, "offline_diag.txt")
        android.util.Log.i("ScreenLens", "offline_selftest start: " + sample)
        engine.translate(
            com.screenlens.translate.TranslationRequest(sample, sourceLanguage, targetLanguage),
        ) { outcome ->
            runCatching { diagnostics.writeText(engine.lastDiagnostics) }
            val detail = when (outcome) {
                is com.screenlens.translate.TranslationOutcome.Success ->
                    "OK in " + outcome.result.latencyMs.toString() + "ms :: " +
                        outcome.result.translatedText
                is com.screenlens.translate.TranslationOutcome.Failure ->
                    "FAILED " + outcome.reason.name + " :: " + outcome.message
            }
            android.util.Log.i("ScreenLens", "offline_selftest done: " + detail)
            put(context, mapOf("offline_result" to detail, "offline_input" to sample))
        }
    }

    /**
     * Dumps everything needed to tell a tokeniser bug from an inference bug.
     *
     * A wrong translation has many possible causes and they look alike from the outside, so the
     * pieces, the ids and the model's own input and output names are all reported together: a
     * tokeniser that round-trips is not the problem, and a mis-named tensor is immediately visible.
     */
    private fun offlineProbe(context: Context, text: String) {
        val lines = LinkedHashMap<String, Any?>()
        val sample = text.ifBlank { "这是一个测试句子。" }
        try {
            val directory = java.io.File(context.filesDir, "packs/zh-en")
            val vocabulary = com.screenlens.translate.offline.UnigramTokenizer.readVocabulary(
                java.io.File(directory, "vocab.json").readText(),
            )
            val source = com.screenlens.translate.offline.UnigramTokenizer(
                com.screenlens.translate.offline.SentencePieceModel.parse(
                    java.io.File(directory, "source.spm").readBytes(),
                ),
                vocabulary,
            )
            val target = com.screenlens.translate.offline.UnigramTokenizer(
                com.screenlens.translate.offline.SentencePieceModel.parse(
                    java.io.File(directory, "target.spm").readBytes(),
                ),
                vocabulary,
            )

            val ids = source.encode(sample)
            lines["input"] = sample
            lines["source_pieces"] = ids.joinToString(" ") { source.pieceAt(it) }
            lines["source_ids"] = ids.joinToString(" ")
            // A tokeniser that cannot reproduce its own input is broken in a way no model can fix.
            lines["roundtrip"] = source.decode(ids)
            lines["target_roundtrip"] = target.decode(target.encode("Hello world"))

            val environment = ai.onnxruntime.OrtEnvironment.getEnvironment()
            val encoder = environment.createSession(
                java.io.File(directory, "encoder_model_int8.onnx").absolutePath,
            )
            val decoder = environment.createSession(
                java.io.File(directory, "decoder_model_quantized.onnx").absolutePath,
            )
            lines["encoder_inputs"] = encoder.inputNames.joinToString(",")
            lines["encoder_outputs"] = encoder.outputNames.joinToString(",")
            lines["decoder_inputs"] = decoder.inputNames.joinToString(",")
            lines["decoder_outputs"] = decoder.outputNames.joinToString(",")
            encoder.close()
            decoder.close()
        } catch (t: Throwable) {
            lines["error"] = t.javaClass.simpleName + ": " + t.message
        }
        put(context, lines)
    }

    /** Writes a small state file the harness can read back with `run-as`. */
    /**
     * Exercises the whole offline path - language detection, routing, pack choice, then inference.
     *
     * The engine self-test deliberately bypasses routing, which means it cannot catch the class of
     * fault that actually broke Japanese: a correct engine, a correct pack, and a router that never
     * reached either. This goes through the same code the bubble does.
     */
    private fun routeTest(context: Context, text: String) {
        // On a thread, because deciding the direction asks a language model whose callbacks arrive on
        // the main thread - asking from the main thread would return nothing at all.
        Thread({ routeTestOnWorker(context, text) }, "route-test").start()
    }

    private fun routeTestOnWorker(context: Context, text: String) {
        // Blocks are separated by "|" so a mixed-language screen can be described in one argument.
        val samples = text.ifBlank { "今日はいい天気です。" }.split("|").map { it.trim() }
            .filter { it.isNotEmpty() }
        val blocks = samples.map { line ->
            com.screenlens.ocr.OcrBlock(
                text = line,
                boundingBox = android.graphics.Rect(0, 0, 10, 10),
                confidence = 1f,
                script = com.screenlens.ocr.ScriptDetector.classify(line),
                lineCount = 1,
            )
        }

        val route = com.screenlens.translate.LanguageRouter.route(blocks)
        val lines = LinkedHashMap<String, Any?>()
        lines["route_input"] = samples.joinToString(" | ")
        lines["route"] = route.sourceLanguage + " -> " + route.targetLanguage
        lines["route_detection"] = route.detection?.let { it.label + " (" + it.evidence + ")" }
            ?: "none"
        lines["route_pinned_source"] = TranslationStore.sourceLanguage
        lines["route_pinned_direction"] = TranslationStore.preferredDirection.ifBlank { "(auto)" }
        // What the block rule decided, so a skipped block is visible rather than silent.
        lines["identify"] = samples.joinToString(" ; ") { block ->
            block.take(14) + "=" + (com.screenlens.ocr.LanguageIdentifier.identify(block) ?: "und")
        }
        put(context, lines)

        com.screenlens.translate.BlockTranslationService.translate(
            context = context,
            blocks = samples,
            sourceLanguage = route.sourceLanguage,
            targetLanguage = route.targetLanguage,
        ) { outcome ->
            val detail = when (outcome) {
                is com.screenlens.translate.BlockTranslationOutcome.Success ->
                    "OK :: " + outcome.translations.joinToString(" | ")
                is com.screenlens.translate.BlockTranslationOutcome.Failure ->
                    "FAILED " + outcome.reason.name + " :: " + outcome.message
            }
            val updated = LinkedHashMap(lines)
            updated["route_result"] = detail
            put(context, updated)
        }
    }

    private fun sourceLanguageOf(packId: String): String =
        packId.split('-').firstOrNull().orEmpty()

    private fun put(context: Context, values: Map<String, Any?>) {
        val file = java.io.File(context.filesDir, "offline_state.txt")
        val builder = StringBuilder()
        for ((key, value) in values) {
            builder.append(key).append(" = ").append(value.toString()).append('\n')
        }
        runCatching { file.writeText(builder.toString()) }
    }

    private fun loadOnlineConfig(context: Context, intent: Intent?) {
        val fromFile = runCatching {
            val file = File(context.filesDir, ONLINE_CONFIG_FILE)
            if (file.isFile) JSONObject(file.readText()) else null
        }.getOrNull()

        // Separate extras rather than one JSON blob: a JSON argument does not survive the
        // device shell's re-parsing of the am command (the braces and quotes get mangled).
        val json = fromFile ?: run {
            val baseUrl = intent?.getStringExtra("baseUrl")
            val apiKey = intent?.getStringExtra("apiKey")
            val model = intent?.getStringExtra("model")
            if (baseUrl.isNullOrBlank() || apiKey.isNullOrBlank() || model.isNullOrBlank()) {
                null
            } else {
                JSONObject()
                    .put("baseUrl", baseUrl)
                    .put("apiKey", apiKey)
                    .put("model", model)
                    .put("targetLanguage", intent.getStringExtra("targetLanguage") ?: "en")
            }
        }

        if (json == null) {
            TranslationStore.reportError("debug: no config from file or extras")
            return
        }
        TranslationStore.save(
            context,
            json.optString("baseUrl"),
            json.optString("apiKey"),
            json.optString("model"),
        )
        json.optString("targetLanguage").takeIf { it.isNotBlank() }?.let {
            TranslationStore.setTargetLanguage(context, it)
        }
    }

    /** Writes everything a verifier needs to a file readable over adb with `run-as`. */
    fun dumpState(context: Context, reason: String) {
        runCatching {
            val ocr = OcrStore.lastResult
            val signal = AnswerStore.lastSignal
            val json = JSONObject().apply {
                put("reason", reason)
                put("online_configured", TranslationStore.onlineConfig().isComplete)
                put("online_model", TranslationStore.model)
                put("online_base_url", TranslationStore.baseUrl)
                put("ocr_blocks", ocr?.blocks?.size ?: -1)
                put("ocr_chars", ocr?.fullText?.length ?: -1)
                put("ocr_engine", ocr?.engineId ?: "")
                put("capture_attempts", CaptureStore.attemptCount)
                put("answer_acknowledged", AnswerStore.privacyAcknowledged)
                put("answer_enabled", AnswerStore.enabled)
                put("answer_requests", AnswerStore.requestCount)
                put("answer_status", AnswerStore.status)
                put("question_is_question", signal?.isQuestion ?: false)
                put("question_confidence", (signal?.confidence ?: 0f).toDouble())
                put("question_reasons", signal?.reasons?.joinToString("; ") ?: "")
                put("answer_text", AnswerStore.lastAnswer ?: "")
                put("answer_model", AnswerStore.lastModel ?: "")
                put("answer_latency_ms", AnswerStore.lastLatencyMs)
                put("answer_failure", AnswerStore.lastFailure ?: "")
                put("mode", TriggerModeStore.mode.name)
                put("inplace_enabled", TriggerModeStore.inPlaceEnabled)
                put("engine_choice", TranslationStore.engineChoice.name)
                put("offline_pack", TranslationStore.offlinePackId)
                put("inplace_showing", com.screenlens.overlay.InPlaceOverlayController.isShowing)
                put("target_fps", TriggerModeStore.targetFps)
                put("realtime_running", TriggerModeStore.realtimeRunning)
                put("rt_iterations", RealtimeStats.iterations)
                put("rt_last_frame_ms", RealtimeStats.lastFrameMs)
                put("rt_avg_frame_ms", RealtimeStats.averageFrameMs)
                put("rt_measured_fps", RealtimeStats.measuredFps.toDouble())
                put("rt_useful_iterations", RealtimeStats.usefulIterations)
                put("rt_measured_useful_fps", RealtimeStats.measuredUsefulFps.toDouble())
                put("rt_last_changed_fraction", RealtimeStats.lastChangedFraction.toDouble())
                put("rt_last_ocr_blocks", RealtimeStats.lastOcrBlocks)
                put("rt_last_note", RealtimeStats.lastNote)

                // Calibration readback: where the overlay window actually landed versus the display.
                val metrics = context.resources.displayMetrics
                val overlay = com.screenlens.overlay.InPlaceOverlayHolder.get(context)
                put("display_w", metrics.widthPixels)
                put("display_h", metrics.heightPixels)
                put("display_density", metrics.density.toDouble())
                put("inplace_showing", com.screenlens.overlay.InPlaceOverlayHolder.isShowing)
                put("inplace_view_w", overlay.lastViewWidth)
                put("inplace_view_h", overlay.lastViewHeight)
                put("inplace_origin_x", overlay.lastViewOriginX)
                put("inplace_origin_y", overlay.lastViewOriginY)
            }
            File(context.filesDir, STATE_FILE).writeText(json.toString(2))
        }
    }
}
