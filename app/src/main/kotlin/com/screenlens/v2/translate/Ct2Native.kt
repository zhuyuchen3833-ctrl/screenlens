package com.screenlens.v2.translate

object Ct2Native {
    init {
        System.loadLibrary("screenlens_ct2")
    }

    external fun nativeLoad(modelDir: String, numThreads: Int): Long

    external fun nativeTranslateBatch(
        handle: Long,
        sources: Array<Array<String>>,
        beamSize: Int,
        repetitionPenalty: Float,
        maxDecodingLength: Int,
    ): Array<Array<String>>

    external fun nativeClose(handle: Long)
}
