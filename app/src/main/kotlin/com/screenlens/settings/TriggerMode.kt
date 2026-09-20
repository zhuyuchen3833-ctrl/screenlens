package com.screenlens.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How the user wants ScreenLens to be driven.
 *
 * The human asked for this to be an explicit choice rather than something the app decides:
 *  - [MANUAL] - the user decides when and what to translate (the floating bubble);
 *  - [REALTIME] - the app watches continuously and translates as the screen changes.
 *
 * Brief 4.2 requires the same distinction, plus the rule that real-time mode is only ever started
 * deliberately, shows a persistent notification, and warns about battery and heat first.
 */
enum class TriggerMode {
    MANUAL,
    REALTIME,
    ;

    val label: String
        get() = when (this) {
            MANUAL -> "Self-directed"
            REALTIME -> "Real-time"
        }

    val description: String
        get() = when (this) {
            MANUAL ->
                "Nothing happens until you ask. Long-press the bubble to read and translate the " +
                    "screen once. Lowest battery cost, and the only mode where a request is sent " +
                    "because you decided to send it."
            REALTIME ->
                "ScreenLens keeps looking at the screen, notices when the text changes, and " +
                    "translates what changed. It costs battery and generates heat, and it will " +
                    "send more requests to your AI endpoint than you would make by hand."
        }
}

object TriggerModeStore {

    var mode: TriggerMode by mutableStateOf(TriggerMode.MANUAL)
        private set

    /**
     * Target rate for real-time mode. The brief caps this at 5 FPS; the achievable rate is far
     * lower than that once capture and OCR are counted, which the diagnostics screen reports as a
     * measured number rather than a target.
     */
    var targetFps: Int by mutableStateOf(DEFAULT_FPS)
        private set

    var realtimeRunning: Boolean by mutableStateOf(false)

    var batteryWarningAcknowledged: Boolean by mutableStateOf(false)
        private set

    /**
     * Whether a long-press replaces the text on screen instead of showing a result card.
     *
     * Off by default: the card is the safe answer and always works, while the in-place renderer draws
     * over whatever the user is looking at. Brief 4.6 requires this to sit behind a flag with the card
     * as the fallback, which is exactly this switch.
     */
    var inPlaceEnabled: Boolean by mutableStateOf(false)
        private set

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = runCatching {
            TriggerMode.valueOf(prefs.getString(KEY_MODE, TriggerMode.MANUAL.name) ?: "")
        }.getOrDefault(TriggerMode.MANUAL)
        targetFps = prefs.getInt(KEY_FPS, DEFAULT_FPS).coerceIn(MIN_FPS, MAX_FPS)
        batteryWarningAcknowledged = prefs.getBoolean(KEY_WARNED, false)
        inPlaceEnabled = prefs.getBoolean(KEY_IN_PLACE, false)
    }

    fun setMode(context: Context, value: TriggerMode) {
        mode = value
        prefs(context).edit().putString(KEY_MODE, value.name).apply()
    }

    fun setTargetFps(context: Context, value: Int) {
        targetFps = value.coerceIn(MIN_FPS, MAX_FPS)
        prefs(context).edit().putInt(KEY_FPS, targetFps).apply()
    }

    fun setInPlaceEnabled(context: Context, value: Boolean) {
        inPlaceEnabled = value
        prefs(context).edit().putBoolean(KEY_IN_PLACE, value).apply()
        if (!value) com.screenlens.overlay.InPlaceOverlayHolder.clear()
    }

    fun acknowledgeBatteryWarning(context: Context) {
        batteryWarningAcknowledged = true
        prefs(context).edit().putBoolean(KEY_WARNED, true).apply()
    }

    /** Millisecond interval between iterations, derived from the target rate. */
    val intervalMs: Long get() = 1000L / targetFps.coerceIn(MIN_FPS, MAX_FPS)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    const val MIN_FPS = 1
    const val MAX_FPS = 5
    const val DEFAULT_FPS = 2
    private const val PREFS = "screenlens_mode"
    private const val KEY_MODE = "trigger_mode"
    private const val KEY_FPS = "target_fps"
    private const val KEY_WARNED = "battery_warning_acknowledged"
    private const val KEY_IN_PLACE = "in_place_enabled"
}
