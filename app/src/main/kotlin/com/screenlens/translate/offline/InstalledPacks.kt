package com.screenlens.translate.offline

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Finds the model packs that are actually present on the device.
 *
 * The catalog describes what *could* be downloaded; this describes what *is* here. Both are needed:
 * the catalog drives downloads, and this drives the engine, so a pack that was sideloaded rather than
 * downloaded still works, and a pack that was deleted stops being offered.
 *
 * A directory counts as a pack when it holds everything the engine needs, identified by shape rather
 * than by exact filename for the same reason the engine does it - the manifest names its own files.
 *
 * The language pair comes from a `pack.json` inside the directory when one is present, and otherwise
 * from the directory's own name in `source-target` form, which is how downloaded packs are named.
 */
object InstalledPacks {

    data class InstalledPack(
        val id: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val directory: File,
        val fileNames: List<String>,
    ) {
        /** Short label for the picker, e.g. "zh -> en". */
        val label: String get() = sourceLanguage + " -> " + targetLanguage
    }

    fun scan(context: Context): List<InstalledPack> {
        val root = File(context.filesDir, "packs")
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { describe(it) }
            .sortedBy { it.label }
    }

    fun find(context: Context, sourceLanguage: String, targetLanguage: String): InstalledPack? =
        scan(context).firstOrNull {
            it.sourceLanguage == sourceLanguage && it.targetLanguage == targetLanguage
        }

    fun findById(context: Context, id: String): InstalledPack? =
        scan(context).firstOrNull { it.id == id }

    /** A route through installed packs, direct or with one pivot in between. */
    data class Route(
        val packs: List<InstalledPack>,
        /** The language translated through, when a pivot is involved. */
        val pivot: String?,
    ) {
        val hops: Int get() = packs.size
    }

    /**
     * Finds how to get from one language to another using what is installed.
     *
     * A direct pack always wins. Failing that, **one pivot** is tried: en -> zh followed by zh -> ja
     * covers en -> ja without an en-ja pack existing, and that is worth having, because the alternative
     * is that two useful packs sit there while a third direction is refused.
     *
     * Only one pivot, and never the same pack twice. Chaining more would compound error - each hop
     * translates an already-translated text, and the second model has no way to know it - so two hops
     * is where the quality argument stops being defensible.
     */
    fun findRoute(
        packs: List<InstalledPack>,
        sourceLanguage: String,
        targetLanguage: String,
    ): Route? {
        packs.firstOrNull {
            it.sourceLanguage == sourceLanguage && it.targetLanguage == targetLanguage
        }?.let { return Route(listOf(it), null) }

        for (first in packs.filter { it.sourceLanguage == sourceLanguage }) {
            val middle = first.targetLanguage
            if (middle == sourceLanguage) continue
            val second = packs.firstOrNull {
                it.sourceLanguage == middle && it.targetLanguage == targetLanguage
            }
            if (second != null) return Route(listOf(first, second), middle)
        }
        return null
    }

    /**
     * What would make a direction possible, for the message shown when nothing can.
     *
     * Naming the missing pack is the difference between an error the user can act on and one they
     * cannot: "no pack for en to ja" is a dead end, while "install a zh to ja pack, or use online"
     * is a next step.
     */
    fun missingLink(
        packs: List<InstalledPack>,
        sourceLanguage: String,
        targetLanguage: String,
    ): String {
        val reachable = packs
            .filter { it.sourceLanguage == sourceLanguage }
            .map { it.targetLanguage }
            .distinct()

        if (reachable.isEmpty()) {
            return "Nothing starts from " + sourceLanguage + "."
        }
        val suggestion = reachable.joinToString(" or ") {
            it + " to " + targetLanguage
        }
        return "A pack translating " + sourceLanguage + " to " + targetLanguage +
            " is needed, or a pair like " + suggestion + " alongside a pack from there to " +
            targetLanguage + "."
    }

    private fun describe(directory: File): InstalledPack? {
        val files = directory.listFiles().orEmpty().filter { it.isFile }
        val names = files.map { it.name }
        val missing = missingPieces(names)
        if (missing.isNotEmpty()) return null

        val pair = declaredPair(directory) ?: pairFromName(directory.name) ?: return null
        return InstalledPack(directory.name, pair.first, pair.second, directory, names)
    }

    /** What a pack directory is lacking, in the words the interface should use. */
    private fun missingPieces(names: List<String>): List<String> {
        val missing = ArrayList<String>()
        if (!names.any { it.endsWith(".onnx") && it.contains("encoder") }) missing.add("an encoder")
        if (!names.any { it.endsWith(".onnx") && it.contains("decoder") }) missing.add("a decoder")
        if (!names.any { it.endsWith("source.spm") }) missing.add("source.spm")
        if (!names.any { it.endsWith("target.spm") }) missing.add("target.spm")
        if (!names.any { it == "vocab.json" }) missing.add("vocab.json")
        return missing
    }

    /**
     * Directories that look like packs but cannot be used, with what they are missing.
     *
     * A pack that is silently absent is indistinguishable from one that was never installed, and the
     * first release shipped exactly that: the Chinese-to-English directory was missing its
     * `vocab.json`, so the direction simply did not appear and nothing anywhere said why.
     */
    fun incomplete(context: Context): List<String> {
        val root = File(context.filesDir, "packs")
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { directory ->
                val names = directory.listFiles().orEmpty().filter { it.isFile }.map { it.name }
                if (names.isEmpty()) return@mapNotNull null
                val missing = missingPieces(names)
                if (missing.isEmpty()) return@mapNotNull null
                directory.name + " (missing " + missing.joinToString(", ") + ")"
            }
    }

    private fun declaredPair(directory: File): Pair<String, String>? {
        val descriptor = File(directory, "pack.json")
        if (!descriptor.isFile) return null
        return runCatching {
            val json = JSONObject(descriptor.readText())
            val source = json.optString("sourceLanguage")
            val target = json.optString("targetLanguage")
            if (source.isBlank() || target.isBlank()) null else source to target
        }.getOrNull()
    }

    private fun pairFromName(name: String): Pair<String, String>? {
        val parts = name.split('-')
        if (parts.size != 2) return null
        if (parts[0].isBlank() || parts[1].isBlank()) return null
        return parts[0] to parts[1]
    }
}
