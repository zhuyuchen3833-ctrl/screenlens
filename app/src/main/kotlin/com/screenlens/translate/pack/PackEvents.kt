package com.screenlens.translate.pack

/** Progress events from a resumable download. */
sealed interface PackEvent {
    /** Emitted once the response headers are in, before any bytes are read. */
    data class Started(val resuming: Boolean, val alreadyHaveBytes: Long) : PackEvent

    data class Progress(val writtenBytes: Long, val totalBytes: Long) : PackEvent

    data class FileComplete(val sizeBytes: Long, val sha256: String) : PackEvent

    data class Failed(val message: String) : PackEvent
}

/** What the filesystem currently holds for a pack. */
enum class PackState {
    /** Nothing on disk. */
    ABSENT,

    /** A partial download exists and can be resumed. */
    PARTIAL,

    /** Every declared file is present with the expected size. */
    COMPLETE,
}
