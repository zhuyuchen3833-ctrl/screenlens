package com.screenlens.diagnostics

import android.content.Context
import java.io.File

/**
 * ROM-proof record of trigger events.
 *
 * The reference device (OriginOS 6 on Android 16, `persist.sys.vivolog.state=off`) silently
 * drops app-level logcat output: a `Log.i` from this app never reaches `adb logcat`, even though
 * a log written by the adb shell itself does. Verified by measurement - see
 * docs/DEVICE_NOTES.md.
 *
 * Because the M2 acceptance criterion ("long-press fires N/N times in several apps") has to be
 * measurable, every trigger is also appended to a file in app-private storage, which can be read
 * back over adb with `run-as`. Logging is kept as well, for devices that do not suppress it.
 */
object LongPressRecorder {

    private const val FILE_NAME = "trigger_events.log"

    /**
     * Appends one event line. [event] may carry its own detail (dimensions, source, latency) so a
     * single line is self-contained evidence and does not need the app UI to interpret it.
     */
    fun record(context: Context, event: String) {
        runCatching {
            File(context.filesDir, FILE_NAME)
                .appendText(event + " " + System.currentTimeMillis() + "\n")
        }
    }

    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }
}
