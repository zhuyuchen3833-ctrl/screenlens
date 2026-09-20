package com.screenlens.translate.pack

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Downloads, verifies and stores model packs.
 *
 * Requirements taken from brief section 4.4(b): downloads must be resumable and cancellable, the
 * checksum must be verified **before** a pack is treated as usable, and nothing may be activated on
 * the strength of a partial file.
 *
 * Resume is implemented with an HTTP `Range` request against a `.part` file. If the server ignores
 * the range and answers 200 instead of 206, the partial file is discarded and the download restarts
 * rather than appending a second copy of the beginning onto the first - that failure mode would
 * produce a file of the right length with the wrong contents, which is exactly the kind of silent
 * corruption a checksum is there to catch but should never be allowed to reach.
 */
class ModelPackManager(private val context: Context) {

    private val executor = Executors.newSingleThreadExecutor()

    private val packsRoot: File get() = File(context.filesDir, "packs")

    fun packDir(packId: String): File = File(packsRoot, packId)

    fun payloadFile(packId: String, fileName: String): File = File(packDir(packId), fileName)

    fun partialFile(packId: String, fileName: String): File =
        File(packDir(packId), fileName + PART_SUFFIX)

    fun partialBytes(packId: String, fileName: String): Long =
        partialFile(packId, fileName).takeIf { it.isFile }?.length() ?: 0L

    fun stateOf(descriptor: PackDescriptor): PackState {
        val dir = packDir(descriptor.id)
        if (descriptor.files.all { payloadFile(descriptor.id, it.name).length() == it.sizeBytes &&
                payloadFile(descriptor.id, it.name).isFile }) {
            return PackState.COMPLETE
        }
        val hasPartial = descriptor.files.any { partialBytes(descriptor.id, it.name) > 0L }
        return if (hasPartial) PackState.PARTIAL else PackState.ABSENT
    }

    fun snapshot(catalog: PackCatalog): Pair<Map<String, PackState>, Map<String, Long>> {
        val states = HashMap<String, PackState>()
        val partials = HashMap<String, Long>()
        for (pack in catalog.packs) {
            states[pack.id] = stateOf(pack)
            partials[pack.id] = pack.files.sumOf { partialBytes(pack.id, it.name) }
        }
        return states to partials
    }

    fun deletePack(packId: String): Boolean = packDir(packId).deleteRecursively()

    fun loadBundledCatalog(assetPath: String = BUNDLED_CATALOG): PackCatalog {
        val json = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        return PackCatalog.parse(json)
    }

    /**
     * Downloads one file, resuming when a partial exists. [onEvent] is invoked from a worker thread.
     */
    fun downloadFile(
        descriptor: PackDescriptor,
        file: PackFile,
        resolvedUrl: String,
        onEvent: (PackEvent) -> Unit,
    ) {
        executor.execute {
            try {
                val dir = packDir(descriptor.id)
                if (!dir.isDirectory && !dir.mkdirs()) {
                    onEvent(PackEvent.Failed("Could not create the pack directory."))
                    return@execute
                }

                val partial = partialFile(descriptor.id, file.name)
                var existing = if (partial.isFile) partial.length() else 0L

                val connection = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    if (existing > 0L) {
                        setRequestProperty("Range", "bytes=" + existing.toString() + "-")
                    }
                }
                connection.connect()

                val code = connection.responseCode
                val serverHonouredRange = existing > 0L && code == HttpURLConnection.HTTP_PARTIAL
                if (existing > 0L && !serverHonouredRange) {
                    // The server ignored the range. Start over instead of corrupting the file.
                    partial.delete()
                    existing = 0L
                }
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    onEvent(PackEvent.Failed("HTTP " + code.toString() + " from " + resolvedUrl))
                    connection.disconnect()
                    return@execute
                }

                onEvent(PackEvent.Started(resuming = serverHonouredRange, alreadyHaveBytes = existing))

                var written = existing
                connection.inputStream.use { input ->
                    FileOutputStream(partial, true).use { output ->
                        val buffer = ByteArray(BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            written += read
                            onEvent(PackEvent.Progress(written, file.sizeBytes))
                        }
                    }
                }
                connection.disconnect()

                if (written != file.sizeBytes) {
                    onEvent(
                        PackEvent.Failed(
                            "Expected " + file.sizeBytes.toString() + " bytes but received " +
                                written.toString() + ". The partial file was kept so the download " +
                                "can resume.",
                        ),
                    )
                    return@execute
                }

                val digest = sha256(partial)
                if (!digest.equals(file.sha256, ignoreCase = true)) {
                    partial.delete()
                    onEvent(
                        PackEvent.Failed(
                            "SHA-256 mismatch: the catalog declares " + file.sha256 +
                                " but the download hashes to " + digest +
                                ". The corrupt file was deleted.",
                        ),
                    )
                    return@execute
                }

                val target = payloadFile(descriptor.id, file.name)
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) {
                    onEvent(
                        PackEvent.Failed(
                            "The checksum passed but the file could not be moved into place.",
                        ),
                    )
                    return@execute
                }

                onEvent(PackEvent.FileComplete(target.length(), digest))
            } catch (t: Throwable) {
                onEvent(PackEvent.Failed("Download failed: " + (t.message ?: t.toString())))
            }
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    companion object {
        const val PART_SUFFIX = ".part"
        const val BUNDLED_CATALOG = "packs/catalog.json"
        private const val BUFFER_BYTES = 64 * 1024
    }
}
