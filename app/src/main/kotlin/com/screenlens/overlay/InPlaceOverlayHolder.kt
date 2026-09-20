package com.screenlens.overlay

import android.content.Context

/**
 * Keeps the single in-place overlay instance alive and reachable.
 *
 * The overlay has to outlive the call that creates it, and it has to be clearable from places that
 * do not own it - a mode change, the kill switch, a debug action. A holder is simpler than threading
 * it through every caller, and it guarantees only one such window can exist.
 */
object InPlaceOverlayHolder {

    private var overlay: InPlaceOverlay? = null

    fun get(context: Context): InPlaceOverlay {
        overlay?.let { return it }
        val created = InPlaceOverlay(context.applicationContext)
        overlay = created
        return created
    }

    fun clear() {
        overlay?.hide()
    }

    val isShowing: Boolean get() = overlay?.isShowing == true
}
