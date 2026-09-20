package com.screenlens.translate.offline

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * Unpacks the model packs that ship inside the app.
 *
 * The packs are bundled as assets so the app works with no network at all, but ONNX Runtime opens a
 * **file path**, and an asset lives inside the APK zip - it cannot be read in place. So each pack is
 * copied out to the app private storage the first time it is needed.
 *
 * The copy is done once and its result is the pack directory the rest of the app already knows how to
 * read, which means nothing downstream has to care whether a pack came from the APK, a download, or a
 * folder the user picked. All three end up in the same place.
 *
 * **Progress is reported rather than hidden**: the largest pack is 238 MB, and a first launch that
 * appears frozen for ten seconds is indistinguishable from a hang.
 */
object BundledPacks {

    /** Where the bundled packs live inside the APK. */
    private const val ASSET_ROOT = "packs"

    var copying: Boolean by mutableStateOf(false)
        private set
    var copiedBytes: Long by mutableStateOf(0L)
        private set
    var totalBytes: Long by mutableStateOf(0L)
        private set
    var status: String by mutableStateOf("")
        private set

    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (copiedBytes.toFloat() / totalBytes.toFloat())

    /** Ids of the packs shipped inside this build. */
    fun bundledIds(context: Context): List<String> =
        runCatching { context.assets.list(ASSET_ROOT)?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .sorted()

    /**
     * Copies every bundled pack that is not already unpacked.
     *
     * A file already the right size is left alone, so a second launch is nearly free and an
     * interrupted first launch resumes rather than starting again.
     */
    fun ensureAll(context: Context) {
        val ids = bundledIds(context)
        if (ids.isEmpty()) return

        val missing = ids.filter { id -> assetsOf(context, id).any { !it.isUnpacked(context, id) } }
        if (missing.isEmpty()) {
            status = ""
            return
        }

        copying = true
        copiedBytes = 0L
        totalBytes = missing.sumOf { id -> assetsOf(context, id).sumOf { it.size } }
        status = "Unpacking the built-in model packs..."

        try {
            for (id in missing) {
                val directory = File(File(context.filesDir, "packs"), id)
                if (!directory.isDirectory && !directory.mkdirs()) continue
                for (asset in assetsOf(context, id)) {
                    val target = File(directory, asset.name)
                    if (target.length() == asset.size) {
                        copiedBytes += asset.size
                        continue
                    }
                    val assetPath = ASSET_ROOT + "/" + id + "/" + asset.name
                    context.assets.open(assetPath).use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(COPY_BUFFER)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                copiedBytes += read
                            }
                        }
                    }
                }
            }
            // Verified rather than assumed. The first version of this silently skipped every asset
            // whose size could not be read, which produced packs that looked installed and failed
            // inside inference with "the pack has no vocab.json".
            val broken = ids.filter { id -> !looksComplete(File(File(context.filesDir, "packs"), id)) }
            status = if (broken.isEmpty()) {
                ""
            } else {
                "These built-in packs did not unpack completely: " + broken.joinToString(", ")
            }
        } catch (t: Throwable) {
            // A half-copied pack is worse than none: it would be offered and then fail deep inside
            // inference. The message is kept so the next launch can explain itself.
            status = "Unpacking failed: " + (t.message ?: t.toString())
        } finally {
            copying = false
        }
    }

    /** The files the engine cannot run without, checked by the same rules the engine uses. */
    private fun looksComplete(directory: File): Boolean {
        val names = directory.listFiles().orEmpty().filter { it.isFile }.map { it.name }
        return names.any { it.endsWith(".onnx") && it.contains("encoder") } &&
            names.any { it.endsWith(".onnx") && it.contains("decoder") } &&
            names.any { it.endsWith("source.spm") } &&
            names.any { it.endsWith("target.spm") } &&
            names.any { it == "vocab.json" }
    }

    private class Asset(val name: String, val size: Long) {
        fun isUnpacked(context: Context, id: String): Boolean =
            File(File(File(context.filesDir, "packs"), id), name).length() == size
    }

    private fun assetsOf(context: Context, id: String): List<Asset> =
        runCatching {
            context.assets.list(ASSET_ROOT + "/" + id).orEmpty().mapNotNull { name ->
                // list() also returns directories; openFd throws for those rather than reporting a
                // size, so anything unreadable is simply not an asset.
                val path = ASSET_ROOT + "/" + id + "/" + name
                val size = runCatching {
                    context.assets.openFd(path).use { it.length }
                }.getOrNull() ?: return@mapNotNull null
                Asset(name, size)
            }
        }.getOrDefault(emptyList())

    private const val COPY_BUFFER = 1 shl 20
}
