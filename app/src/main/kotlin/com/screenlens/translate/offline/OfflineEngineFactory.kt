package com.screenlens.translate.offline

import com.screenlens.translate.OfflineTranslationEngine
import com.screenlens.translate.pack.PackDescriptor
import com.screenlens.translate.pack.PackFile
import com.screenlens.translate.pack.PackState
import java.io.File

/**
 * Builds an offline engine for one installed pack.
 *
 * A pack found on disk is already downloaded and complete, so the descriptor is assembled from the
 * files actually present rather than from a catalog. That is what lets a sideloaded pack work
 * identically to a downloaded one - a distinction the engine has no reason to care about.
 */
object OfflineEngineFactory {

    fun create(pack: InstalledPacks.InstalledPack): OfflineTranslationEngine {
        val descriptor = PackDescriptor(
            id = pack.id,
            sourceLanguage = pack.sourceLanguage,
            targetLanguage = pack.targetLanguage,
            engine = "opus-mt",
            engineVersion = "onnx",
            files = pack.fileNames.map { PackFile(it, "", File(pack.directory, it).length(), "") },
        )
        return OfflineTranslationEngine(
            findPack = { source, target ->
                if (source == pack.sourceLanguage && target == pack.targetLanguage) descriptor else null
            },
            stateOf = { PackState.COMPLETE },
            fileOf = { _, name -> File(pack.directory, name) },
            anyCompletePack = { true },
        )
    }
}
