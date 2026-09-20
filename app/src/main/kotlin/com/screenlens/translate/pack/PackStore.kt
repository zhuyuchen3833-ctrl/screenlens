package com.screenlens.translate.pack

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Observable state for the pack manager, so the Compose UI can render progress without the manager
 * knowing anything about the UI.
 *
 * The mutators are deliberately NOT named setXxx: a Kotlin `var busy` already generates a JVM
 * `setBusy` method, and declaring `fun setBusy(...)` alongside it is a platform declaration
 * clash rather than a helpful overload.
 */
object PackStore {

    var catalog: PackCatalog? by mutableStateOf(null)
        private set

    var statusMessage: String by mutableStateOf("No catalog loaded.")
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    var progressFraction: Float by mutableStateOf(0f)
        private set

    var progressLabel: String by mutableStateOf("")
        private set

    var lastError: String? by mutableStateOf(null)
        private set

    var states: Map<String, PackState> by mutableStateOf(emptyMap())
        private set

    var partialBytes: Map<String, Long> by mutableStateOf(emptyMap())
        private set

    var log: List<String> by mutableStateOf(emptyList())
        private set

    private var logLines: List<String> = emptyList()

    fun applyCatalog(newCatalog: PackCatalog, message: String) {
        catalog = newCatalog
        statusMessage = message
        lastError = null
    }

    fun updateStatus(message: String) {
        statusMessage = message
    }

    fun reportError(message: String) {
        lastError = message
        statusMessage = message
        busy = false
    }

    fun markBusy(value: Boolean) {
        busy = value
        if (!value) {
            progressFraction = 0f
            progressLabel = ""
        }
    }

    fun updateProgress(fraction: Float, label: String) {
        progressFraction = fraction.coerceIn(0f, 1f)
        progressLabel = label
    }

    fun updateStates(newStates: Map<String, PackState>, newPartialBytes: Map<String, Long>) {
        states = newStates
        partialBytes = newPartialBytes
    }

    fun appendLog(line: String) {
        logLines = (logLines + line).takeLast(MAX_LOG_LINES)
        log = logLines
    }

    private const val MAX_LOG_LINES = 14
}
