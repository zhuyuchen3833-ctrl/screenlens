package com.screenlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.screenlens.R
import com.screenlens.ocr.OcrStore
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import com.screenlens.translate.OnlineTranslationEngine
import com.screenlens.translate.TranslationEngine
import com.screenlens.translate.TranslationEngineChoice
import com.screenlens.translate.TranslationCache
import com.screenlens.translate.TranslationRequest
import com.screenlens.translate.TranslationStore

/**
 * Online translation settings and the translate action.
 *
 * The provider is configured entirely by the user: base URL, key and model. Presets only prefill the
 * first two, and any OpenAI-compatible endpoint can be typed instead. No key is shipped with the app
 * and none is displayed back.
 */
@Composable
fun TranslationSection() {
    val context = LocalContext.current
    val cache = remember { TranslationCache(context) }
    val engine = remember {
        OnlineTranslationEngine(configProvider = { TranslationStore.onlineConfig() }, cache = cache)
    }

    var baseUrlInput by remember { mutableStateOf(TranslationStore.baseUrl) }
    // Free text, not a list: the online engine takes any language name it can read.
    var targetInput by remember { mutableStateOf(TranslationStore.targetLanguage) }
    var sourceInput by remember { mutableStateOf(TranslationStore.sourceLanguage) }
    var modelInput by remember { mutableStateOf(TranslationStore.model) }
    var keyInput by remember { mutableStateOf("") }

    val noTextMessage = stringResource(R.string.ocr_none)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BodyText(stringResource(R.string.translate_desc))

        // The engine is a choice, not a fallback. The two differ in quality, in whether anything
        // leaves the device, and in whether they work without a network.
        BodyText(stringResource(R.string.engine_choice_label))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            EngineOption(
                label = stringResource(R.string.engine_online),
                selected = TranslationStore.engineChoice == TranslationEngineChoice.ONLINE,
                onSelect = { TranslationStore.setEngineChoice(context, TranslationEngineChoice.ONLINE) },
            )
            EngineOption(
                label = stringResource(R.string.engine_offline),
                selected = TranslationStore.engineChoice == TranslationEngineChoice.OFFLINE,
                onSelect = { TranslationStore.setEngineChoice(context, TranslationEngineChoice.OFFLINE) },
            )
        }

        if (TranslationStore.engineChoice == TranslationEngineChoice.OFFLINE) {
            // The same control as the home screen, reading and writing the same setting, so the two
            // screens cannot drift apart.
            PairSelector(context)
        } else {
            // Scrolls rather than wraps: a squeezed preset button becomes a tall column of single
            // words, which is exactly what happened before.
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TranslationStore.presets.forEach { preset ->
                ActionButton(onClick = {
                    baseUrlInput = preset.baseUrl
                    modelInput = preset.model
                    }) { Text(text = preset.name) }
                }
            }

            ActionField(
                value = baseUrlInput,
                onValueChange = { baseUrlInput = it },
                label = stringResource(R.string.label_base_url),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            ActionField(
                value = modelInput,
                onValueChange = { modelInput = it },
                label = stringResource(R.string.label_model),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            ActionField(
                value = keyInput,
                onValueChange = { keyInput = it },
                label = stringResource(
                    if (TranslationStore.apiKeyPresent) {
                        R.string.label_api_key_stored
                    } else {
                        R.string.label_api_key
                    },
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            // Automatic detection, with the counts it decided from, so the choice can be checked
            // rather than trusted.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.auto_detect_label),
                        color = com.screenlens.ui.theme.Palette.OnSurface,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = stringResource(R.string.auto_detect_note),
                        color = com.screenlens.ui.theme.Palette.Muted,
                        fontSize = 12.sp,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = TranslationStore.autoDetectSource,
                    onCheckedChange = { TranslationStore.setAutoDetectSource(context, it) },
                )
            }

            val detected = com.screenlens.translate.LanguageRouter.detect(
                OcrStore.lastResult?.blocks.orEmpty(),
            )
            if (detected != null) {
                MetricRow(
                    label = stringResource(R.string.detected_language),
                    value = detected.label + "  (" + detected.evidence + ")",
                    valueColor = com.screenlens.ui.theme.Palette.Accent,
                )
            }

            // The two engines offer different freedom, so the interface shows different things.
            //
            // A language model can translate between any pair, so online the destination is whatever
            // the user types. An offline pack is one fixed direction, so there the destination is not
            // a choice at all - it is whatever is installed, and the only thing worth showing is which
            // pairs exist.
            if (TranslationStore.engineChoice == TranslationEngineChoice.ONLINE) {
                // Both ends are chosen. A language model can translate any pair, and the user can see
                // the screen, so neither end should be forced on them - but leaving the source as
                // `auto` keeps the common case free of typing.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionField(
                        value = sourceInput,
                        onValueChange = { sourceInput = it },
                        label = stringResource(R.string.label_source_language),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    ActionField(
                        value = targetInput,
                        onValueChange = { targetInput = it },
                        label = stringResource(R.string.label_target_language),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Body(stringResource(R.string.target_any_language))
            } else {
                PairSelector(context)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(onClick = {
                TranslationStore.setSourceLanguage(context, sourceInput)
                TranslationStore.setTargetLanguage(context, targetInput.trim().ifBlank {
                    TranslationStore.deviceLanguage()
                })
                TranslationStore.save(context, baseUrlInput, keyInput, modelInput)
                keyInput = ""
            }) { Text(text = stringResource(R.string.action_save)) }

            ActionButton(
                onClick = {
                    TranslationStore.setSourceLanguage(context, sourceInput)
                    TranslationStore.setTargetLanguage(context, targetInput.trim().ifBlank {
                        TranslationStore.deviceLanguage()
                    })
                    TranslationStore.save(context, baseUrlInput, keyInput, modelInput)
                    keyInput = ""
                    translateLastOcr(context, engine, noTextMessage)
                },
                enabled = !TranslationStore.busy,
            ) { Text(text = stringResource(R.string.action_translate_last)) }
        }

        EmphasisText(TranslationStore.status)
        if (TranslationStore.lastRequestChars > 0) {
            BodyText(
                stringResource(R.string.translation_cache, TranslationStore.lastRequestChars, cache.size),
            )
        }

        if (TranslationStore.streamingText.isNotEmpty()) {
            BodyText(stringResource(R.string.translation_streaming))
            BodyText(TranslationStore.streamingText)
        }

        TranslationStore.lastFailure?.let { failure ->
            EmphasisText(stringResource(R.string.failed_with_reason, failure.reason.name))
        }

        TranslationStore.lastResult?.let { result ->
            Spacer(Modifier.height(2.dp))
            EmphasisText(
                stringResource(
                    R.string.translation_result,
                    result.badge.name,
                    result.engineLabel,
                    result.latencyMs,
                ),
            )
            EmphasisText(result.translatedText)
        }
    }
}

/**
 * Translates the last recognition with whichever engine is selected.
 *
 * The source language is stated rather than detected when offline: an OPUS-MT pack is a fixed
 * direction, so "auto" is meaningless to it and would have to be guessed from the pack anyway.
 */
private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "translate-decision").apply { isDaemon = true }
}

private fun runOnMain(block: () -> Unit) {
    android.os.Handler(android.os.Looper.getMainLooper()).post(block)
}

private fun translateLastOcr(
    context: android.content.Context,
    onlineEngine: OnlineTranslationEngine,
    noTextMessage: String,
) {
    val text = OcrStore.lastResult?.fullText.orEmpty()
    if (text.isBlank()) {
        TranslationStore.reportError(noTextMessage)
        return
    }

    // Deciding the direction now asks a language model, whose callbacks arrive on the main thread;
    // asking from the main thread would be asking from the thread that answers. So the whole decision
    // moves to a worker, and only the state writes come back.
    worker.execute {
        val route = com.screenlens.translate.LanguageRouter.route(
            OcrStore.lastResult?.blocks.orEmpty(),
        )
        runOnMain { continueTranslate(context, onlineEngine, text, route) }
    }
}

private fun continueTranslate(
    context: android.content.Context,
    onlineEngine: OnlineTranslationEngine,
    text: String,
    route: com.screenlens.translate.LanguageRouter.Route,
) {

    if (com.screenlens.translate.LanguageRouter.isAlreadyInTarget(route)) {
        TranslationStore.reportError(
            "The screen is already in " + route.targetLanguage + ".",
        )
        return
    }

    val engine: TranslationEngine
    val source = route.sourceLanguage
    val target = route.targetLanguage

    when (TranslationStore.engineChoice) {
        TranslationEngineChoice.ONLINE -> engine = onlineEngine
        TranslationEngineChoice.OFFLINE -> {
            val installed = com.screenlens.translate.offline.InstalledPacks.scan(context)
            val pack = installed.firstOrNull {
                it.sourceLanguage == source && it.targetLanguage == target
            }
            if (pack == null) {
                TranslationStore.reportError(
                    "No offline pack translates " + source + " into " + target + ". " +
                        "Installed: " +
                        (if (installed.isEmpty()) {
                            "none."
                        } else {
                            installed.joinToString(", ") { it.label } + "."
                        }),
                )
                return
            }
            engine = com.screenlens.translate.offline.OfflineEngineFactory.create(pack)
        }
    }

    TranslationStore.markBusy(true)
    TranslationStore.noteRequestChars(minOf(text.length, 600))
    engine.translate(
        request = TranslationRequest(
            text = text,
            sourceLanguage = source,
            targetLanguage = target,
        ),
        onDelta = { delta -> TranslationStore.appendDelta(delta) },
        callback = { outcome -> TranslationStore.publish(outcome) },
    )
}

/** One radio-style engine button. */
@Composable
private fun EngineOption(label: String, selected: Boolean, onSelect: () -> Unit) {
    androidx.compose.material3.FilterChip(
        selected = selected,
        onClick = onSelect,
        label = { Text(text = label) },
    )
}
