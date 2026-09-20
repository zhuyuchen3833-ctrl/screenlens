package com.screenlens.translate.pack

import org.json.JSONObject

/**
 * One file inside a model pack.
 *
 * `url` may be absolute or relative to the catalog's base URL, which is what lets the same pack be
 * served from a ModelScope mirror, a Gitee release or a private server without rebuilding the app.
 */
data class PackFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class PackDescriptor(
    val id: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val engine: String,
    val engineVersion: String,
    val files: List<PackFile>,
) {
    val totalBytes: Long get() = files.fold(0L) { sum, file -> sum + file.sizeBytes }
}

/**
 * A pack catalog.
 *
 * The brief requires a manifest that declares source language, target language, engine version and
 * per-file hashes, plus a configurable base URL so it can point at a mirror reachable from mainland
 * China (risk R5).
 *
 * Parsing is strict and throws with a precise message: a malformed catalog must fail loudly rather
 * than silently producing an empty pack list the user cannot explain.
 */
data class PackCatalog(
    val manifestVersion: Int,
    val baseUrl: String,
    val packs: List<PackDescriptor>,
) {
    /** Resolves a pack file's URL against the catalog base URL. */
    fun resolve(file: PackFile): String {
        if (file.url.startsWith("http://") || file.url.startsWith("https://")) return file.url
        return baseUrl.trimEnd('/') + "/" + file.url.trimStart('/')
    }

    companion object {
        const val SUPPORTED_MANIFEST_VERSION = 1

        fun parse(json: String): PackCatalog {
            val root = JSONObject(json)
            val version = root.optInt("manifestVersion", -1)
            if (version != SUPPORTED_MANIFEST_VERSION) {
                throw IllegalArgumentException(
                    "Unsupported manifestVersion " + version.toString() +
                        "; this build understands " + SUPPORTED_MANIFEST_VERSION.toString() + ".",
                )
            }
            val baseUrl = root.optString("baseUrl", "")
            val packsArray = root.optJSONArray("packs")
                ?: throw IllegalArgumentException("The catalog has no 'packs' array.")

            val packs = ArrayList<PackDescriptor>(packsArray.length())
            for (index in 0 until packsArray.length()) {
                val packJson = packsArray.getJSONObject(index)
                val id = packJson.getString("id")
                val filesArray = packJson.optJSONArray("files")
                    ?: throw IllegalArgumentException("Pack '" + id + "' has no 'files' array.")
                val files = ArrayList<PackFile>(filesArray.length())
                for (fileIndex in 0 until filesArray.length()) {
                    val fileJson = filesArray.getJSONObject(fileIndex)
                    files.add(
                        PackFile(
                            name = fileJson.getString("name"),
                            url = fileJson.getString("url"),
                            sizeBytes = fileJson.getLong("sizeBytes"),
                            sha256 = fileJson.getString("sha256").lowercase(),
                        ),
                    )
                }
                if (files.isEmpty()) {
                    throw IllegalArgumentException("Pack '" + id + "' lists no files.")
                }
                packs.add(
                    PackDescriptor(
                        id = id,
                        sourceLanguage = packJson.getString("sourceLanguage"),
                        targetLanguage = packJson.getString("targetLanguage"),
                        engine = packJson.getString("engine"),
                        engineVersion = packJson.getString("engineVersion"),
                        files = files,
                    ),
                )
            }
            return PackCatalog(manifestVersion = version, baseUrl = baseUrl, packs = packs)
        }
    }
}
