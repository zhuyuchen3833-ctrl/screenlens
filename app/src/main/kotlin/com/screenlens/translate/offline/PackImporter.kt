package com.screenlens.translate.offline

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/**
 * Copies a model pack the user obtained themselves into the app's pack directory.
 *
 * Without this, a pack has to be pushed in with adb: the engine reads from the app's private storage,
 * and no ordinary file manager can write there. The scanner would happily accept a hand-placed pack,
 * but there was no way to place one - which made the model pack manager useless to anyone who wanted
 * to supply their own models.
 *
 * **The files are identified by role, not by exact name**, using the same rules as the engine:
 * whatever ends in `.onnx` and mentions "encoder" is the encoder, and so on. A user downloading
 * Xenova or onnx-community exports therefore does not have to rename anything.
 *
 * **The language pair comes from the folder name**, which must be `source-target` - `en-zh`, for
 * example. It is the one thing about a pack that cannot be read out of the files themselves: the
 * tokeniser knows the vocabulary, not the language it belongs to.
 */
object PackImporter {

    data class Result(
        val packId: String?,
        val copied: List<String>,
        val message: String,
    ) {
        val succeeded: Boolean get() = packId != null
    }

    /** `en-zh` -> ("en", "zh"). Anything else is rejected with the reason. */
    private fun parsePair(folderName: String): Pair<String, String>? {
        val parts = folderName.trim().lowercase().split('-')
        if (parts.size != 2) return null
        val source = parts[0].trim()
        val target = parts[1].trim()
        if (source.length !in 2..5 || target.length !in 2..5) return null
        if (!source.all { it.isLetter() } || !target.all { it.isLetter() }) return null
        return source to target
    }

    fun import(context: Context, treeUri: Uri): Result {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return Result(null, emptyList(), "That folder could not be opened.")

        val folderName = root.name?.trim().orEmpty()
        val pair = parsePair(folderName)
            ?: return Result(
                null,
                emptyList(),
                "The folder must be named source-target, for example en-zh. This one is called '" +
                    folderName.ifBlank { "(unnamed)" } + "'.",
            )

        val files = collect(root)
        if (files.isEmpty()) {
            return Result(null, emptyList(), "That folder has no files in it.")
        }

        val encoder = files.firstOrNull { it.name?.endsWith(".onnx") == true && it.name!!.contains("encoder") }
        val decoder = files.firstOrNull { it.name?.endsWith(".onnx") == true && it.name!!.contains("decoder") }
        val sourceSp = files.firstOrNull { it.name?.endsWith("source.spm") == true }
        val targetSp = files.firstOrNull { it.name?.endsWith("target.spm") == true }
        val vocabulary = files.firstOrNull { it.name == "vocab.json" }

        val missing = ArrayList<String>()
        if (encoder == null) missing.add("an encoder .onnx")
        if (decoder == null) missing.add("a decoder .onnx")
        if (sourceSp == null) missing.add("source.spm")
        if (targetSp == null) missing.add("target.spm")
        if (vocabulary == null) missing.add("vocab.json")
        if (missing.isNotEmpty()) {
            return Result(
                null,
                emptyList(),
                "That folder is missing " + missing.joinToString(", ") +
                    ". A pack needs an ONNX encoder and decoder plus the two SentencePiece models " +
                    "and the vocabulary.",
            )
        }

        val destination = File(File(context.filesDir, "packs"), folderName)
        if (!destination.isDirectory && !destination.mkdirs()) {
            return Result(null, emptyList(), "The pack folder could not be created.")
        }

        val copied = ArrayList<String>()
        // config.json is optional but carries the generation settings, so it is taken when present.
        val wanted = listOfNotNull(
            encoder,
            decoder,
            sourceSp,
            targetSp,
            vocabulary,
            files.firstOrNull { it.name == "config.json" },
        )

        for (document in wanted) {
            val name = document.name ?: continue
            val target = File(destination, name)
            try {
                context.contentResolver.openInputStream(document.uri).use { input ->
                    if (input == null) return Result(null, copied, "Could not read " + name + ".")
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                copied.add(name)
            } catch (t: Throwable) {
                // A partial pack is worse than none: it would be offered and then fail deep inside
                // inference. The half-copied directory is removed instead.
                destination.deleteRecursively()
                return Result(
                    null,
                    copied,
                    "Copying " + name + " failed: " + (t.message ?: t.toString()),
                )
            }
        }

        // Written by the importer because the folder name is the only place the pair was recorded.
        runCatching {
            File(destination, "pack.json").writeText(
                "{\"sourceLanguage\":\"" + pair.first + "\",\"targetLanguage\":\"" +
                    pair.second + "\"}\n",
            )
        }

        return Result(
            folderName,
            copied,
            "Imported " + copied.size + " files for " + pair.first + " to " + pair.second + ".",
        )
    }

    /** Depth-first, because a downloaded export often keeps its ONNX files in an `onnx/` subfolder. */
    private fun collect(root: DocumentFile): List<DocumentFile> {
        val found = ArrayList<DocumentFile>()
        for (child in root.listFiles()) {
            if (child.isDirectory) {
                found.addAll(collect(child))
            } else if (child.isFile) {
                found.add(child)
            }
        }
        return found
    }
}
