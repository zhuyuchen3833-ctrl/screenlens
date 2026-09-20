package com.screenlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.screenlens.R
import com.screenlens.translate.pack.ModelPackManager
import com.screenlens.translate.pack.PackCatalog
import com.screenlens.translate.pack.PackDescriptor
import com.screenlens.translate.pack.PackEvent
import com.screenlens.translate.pack.PackState
import com.screenlens.translate.pack.PackStore

/**
 * The model pack manager: load a catalogue, download packs with resume, verify them, delete them.
 *
 * The catalogue loads itself on first composition: requiring a button press before the user can see
 * which packs exist was both a usability mistake and, on this device, a dependency on a UI tap that
 * is not reliable.
 */
@Composable
fun PackSection() {
    val context = LocalContext.current
    val manager = remember { ModelPackManager(context) }

    var imported by remember {
        androidx.compose.runtime.mutableStateOf<com.screenlens.translate.offline.PackImporter.Result?>(null)
    }

    // Importing is a separate route from downloading: the files come from wherever the user got
    // them, and the app only has to be able to find them afterwards.
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val outcome = com.screenlens.translate.offline.PackImporter.import(context, uri)
            PackStore.updateStatus(outcome.message)
            imported = outcome
        }
    }

    LaunchedEffect(Unit) {
        if (PackStore.catalog == null) {
            try {
                val catalog = manager.loadBundledCatalog()
                PackStore.applyCatalog(
                    catalog,
                    "Loaded the bundled catalogue: " + catalog.packs.size.toString() + " pack(s).",
                )
                refresh(manager, catalog)
            } catch (t: Throwable) {
                PackStore.reportError("Catalogue parse failed: " + (t.message ?: t.toString()))
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // First launch copies the built-in packs out of the APK. Saying so matters: several hundred
        // megabytes takes a moment, and silence looks like a hang.
        if (com.screenlens.translate.offline.BundledPacks.copying) {
            PanelLabel(
                text = stringResource(R.string.pack_builtin),
                accent = com.screenlens.ui.theme.Palette.Accent,
            )
            MetricRow(
                label = stringResource(R.string.pack_unpacking),
                value = (com.screenlens.translate.offline.BundledPacks.progressFraction * 100)
                    .toInt().toString() + "%",
                valueColor = com.screenlens.ui.theme.Palette.Accent,
            )
            androidx.compose.material3.LinearProgressIndicator(
                progress = { com.screenlens.translate.offline.BundledPacks.progressFraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Hairline()
        }

        // A pack directory that cannot be used is named here rather than silently ignored. The first
        // release shipped a Chinese-to-English pack missing its vocab.json, and the direction simply
        // did not appear with nothing anywhere to say why.
        val broken = com.screenlens.translate.offline.InstalledPacks.incomplete(context)
        if (broken.isNotEmpty()) {
            PanelLabel(
                text = stringResource(R.string.pack_incomplete),
                accent = com.screenlens.ui.theme.Palette.Warning,
            )
            broken.forEach { line ->
                Body(line, color = com.screenlens.ui.theme.Palette.Warning)
            }
            Hairline()
        }

        // The requirements come before the button on purpose. A folder that does not meet them does
        // not fail: it loads and then translates badly, which looks like a poor model rather than a
        // bad import.
        PanelLabel(
            text = stringResource(R.string.pack_import_title),
            accent = com.screenlens.ui.theme.Palette.Violet,
        )
        Body(stringResource(R.string.pack_import_req1))
        Body(stringResource(R.string.pack_import_req2))
        Body(stringResource(R.string.pack_import_req3))
        Body(stringResource(R.string.pack_import_req4))
        Body(
            stringResource(R.string.pack_import_warn),
            color = com.screenlens.ui.theme.Palette.Warning,
        )
        ActionButton(
            onClick = { importLauncher.launch(null) },
            tone = com.screenlens.ui.theme.Palette.Violet,
        ) { Text(text = stringResource(R.string.pack_import)) }

        imported?.let { outcome ->
            MetricRow(
                label = stringResource(R.string.pack_import),
                value = if (outcome.succeeded) {
                    outcome.copied.size.toString() + " files"
                } else {
                    "failed"
                },
                valueColor = if (outcome.succeeded) {
                    com.screenlens.ui.theme.Palette.Success
                } else {
                    com.screenlens.ui.theme.Palette.Danger
                },
            )
            Body(
                outcome.message,
                color = if (outcome.succeeded) {
                    com.screenlens.ui.theme.Palette.Muted
                } else {
                    com.screenlens.ui.theme.Palette.Danger
                },
            )
        }
        Hairline()
        BodyText(stringResource(R.string.packs_desc))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(
                onClick = {
                    try {
                        val catalog = manager.loadBundledCatalog()
                        PackStore.applyCatalog(
                            catalog,
                            "Loaded the bundled catalogue: " + catalog.packs.size.toString() + " pack(s).",
                        )
                        refresh(manager, catalog)
                    } catch (t: Throwable) {
                        PackStore.reportError("Catalogue parse failed: " + (t.message ?: t.toString()))
                    }
                },
                enabled = !PackStore.busy,
            ) { Text(text = stringResource(R.string.action_load_catalog)) }

            ActionButton(
                onClick = { PackStore.catalog?.let { refresh(manager, it) } },
                enabled = !PackStore.busy,
            ) { Text(text = stringResource(R.string.action_refresh)) }
        }

        BodyText(PackStore.statusMessage)

        PackStore.catalog?.packs?.forEach { pack ->
            Spacer(Modifier.height(4.dp))
            val state = PackStore.states[pack.id]
            val partial = PackStore.partialBytes[pack.id] ?: 0L

            EmphasisText(pack.id + "   [" + (state?.name ?: "UNKNOWN") + "]")
            BodyText(
                pack.engine + " " + pack.engineVersion + "   " +
                    pack.sourceLanguage + " -> " + pack.targetLanguage + "   " +
                    stringResource(R.string.pack_size, megabytes(pack.totalBytes)),
            )
            if (state == PackState.PARTIAL) {
                BodyText(stringResource(R.string.pack_partial, megabytes(partial)))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    onClick = { PackStore.catalog?.let { downloadPack(manager, it, pack) } },
                    enabled = !PackStore.busy,
                ) { Text(text = stringResource(R.string.action_download)) }

                ActionButton(
                    onClick = {
                        manager.deletePack(pack.id)
                        PackStore.appendLog("Deleted " + pack.id)
                        PackStore.catalog?.let { refresh(manager, it) }
                    },
                    enabled = !PackStore.busy,
                ) { Text(text = stringResource(R.string.action_delete)) }
            }
        }

        if (PackStore.busy) {
            BodyText(
                stringResource(
                    R.string.pack_progress,
                    (PackStore.progressFraction * 100f).toInt(),
                    PackStore.progressLabel,
                    "",
                ),
            )
        }

        PackStore.lastError?.let { error -> BodyText(error) }
        PackStore.log.forEach { line -> BodyText(line) }
    }
}

private fun megabytes(bytes: Long): String =
    String.format("%.1f", bytes.toDouble() / 1048576.0)

private fun refresh(manager: ModelPackManager, catalog: PackCatalog) {
    val (states, partials) = manager.snapshot(catalog)
    PackStore.updateStates(states, partials)
    PackStore.updateStatus("State refreshed.")
}

/**
 * Downloads a pack's files one at a time, then re-reads the on-disk state.
 *
 * Progress is throttled to whole percent: a 53 MB file arrives in ~850 chunks and updating Compose
 * state for every one of them would spend more time recomposing than downloading.
 */
private fun downloadPack(
    manager: ModelPackManager,
    catalog: PackCatalog,
    pack: PackDescriptor,
) {
    PackStore.markBusy(true)
    PackStore.appendLog("Downloading " + pack.id)

    var lastPercent = -1

    fun step(index: Int) {
        if (index >= pack.files.size) {
            PackStore.markBusy(false)
            PackStore.updateStatus("Pack " + pack.id + " downloaded, verified and ready.")
            PackStore.appendLog("Pack " + pack.id + " is complete and verified.")
            refresh(manager, catalog)
            return
        }

        val file = pack.files[index]
        manager.downloadFile(pack, file, catalog.resolve(file)) { event ->
            when (event) {
                is PackEvent.Started -> PackStore.appendLog(
                    if (event.resuming) {
                        "Resuming " + file.name + " at " + event.alreadyHaveBytes.toString() +
                            " bytes (server accepted the Range request)"
                    } else {
                        "Starting " + file.name + " at 0 bytes"
                    },
                )

                is PackEvent.Progress -> {
                    val percent = ((event.writtenBytes * 100) / event.totalBytes).toInt()
                    if (percent != lastPercent) {
                        lastPercent = percent
                        PackStore.updateProgress(
                            percent.toFloat() / 100f,
                            megabytes(event.writtenBytes) + " / " + megabytes(event.totalBytes),
                        )
                    }
                }

                is PackEvent.FileComplete -> {
                    PackStore.appendLog(
                        "Verified " + event.sizeBytes.toString() + " bytes; sha256 " +
                            event.sha256.substring(0, 16) + "...",
                    )
                    step(index + 1)
                }

                is PackEvent.Failed -> PackStore.reportError(event.message)
            }
        }
    }

    step(0)
}
