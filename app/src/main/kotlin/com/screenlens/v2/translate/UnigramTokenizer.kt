package com.screenlens.v2.translate

/**
 * Pure-Kotlin SentencePiece Unigram tokenizer using a character Trie (zero substring allocations)
 * and full Unicode code-point stepping for unknown tokens (emoji / CJK Ext B safe).
 *
 * Designed specifically for CTranslate2: [encodePieces] emits piece strings directly and
 * [decodePieces] detokenizes returned pieces back into readable text.
 */
class UnigramTokenizer(model: SentencePieceModel) {

    private class TrieNode {
        var piece: String? = null
        var score: Float = Float.NEGATIVE_INFINITY
        var children: HashMap<Char, TrieNode>? = null

        fun child(ch: Char): TrieNode? = children?.get(ch)
        fun getOrCreate(ch: Char): TrieNode {
            val map = children ?: HashMap<Char, TrieNode>(2).also { children = it }
            return map.getOrPut(ch) { TrieNode() }
        }
    }

    private val trieRoot = TrieNode()
    private val unknownPenalty: Float = (model.scores.minOrNull() ?: -20f) - 10f

    init {
        for (i in model.pieces.indices) {
            val piece = model.pieces[i]
            if (piece.isEmpty() || piece == UNK || piece == EOS || piece == BOS || piece == PAD) continue
            var node = trieRoot
            for (ch in piece) {
                node = node.getOrCreate(ch)
            }
            if (node.piece == null) {
                node.piece = piece
                node.score = model.scores[i]
            }
        }
    }

    fun encodePieces(text: String, appendEos: Boolean = true): Array<String> {
        val prepared = normalise(text)
        if (prepared.isEmpty()) return emptyArray()

        val len = prepared.length
        val best = FloatArray(len + 1) { Float.NEGATIVE_INFINITY }
        val bestPiece = arrayOfNulls<String>(len + 1)
        val bestStart = IntArray(len + 1) { -1 }
        best[0] = 0f

        var start = 0
        while (start < len) {
            if (best[start] == Float.NEGATIVE_INFINITY) {
                start++
                continue
            }
            var taken = false
            var node: TrieNode? = trieRoot
            var end = start
            while (end < len) {
                node = node?.child(prepared[end]) ?: break
                end++
                val piece = node.piece
                if (piece != null) {
                    val candidate = best[start] + node.score
                    if (candidate > best[end]) {
                        best[end] = candidate
                        bestPiece[end] = piece
                        bestStart[end] = start
                    }
                    taken = true
                }
            }
            val step = Character.charCount(prepared.codePointAt(start))
            val next = start + step
            if (!taken && next <= len && best[next] == Float.NEGATIVE_INFINITY) {
                best[next] = best[start] + unknownPenalty
                bestPiece[next] = UNK
                bestStart[next] = start
            }
            start++
        }

        if (bestPiece[len] == null) return emptyArray()

        val list = ArrayList<String>(len + if (appendEos) 1 else 0)
        var cursor = len
        while (cursor > 0) {
            list.add(bestPiece[cursor] ?: UNK)
            cursor = bestStart[cursor]
        }
        list.reverse()
        if (appendEos) list.add(EOS)
        return list.toTypedArray()
    }

    fun decodePieces(pieces: Array<String>): String {
        val sb = StringBuilder()
        for (p in pieces) {
            if (p.isEmpty() || p == UNK || p == PAD || p == EOS || p == BOS) continue
            sb.append(p)
        }
        return sb.toString().replace(METASPACE, " ").trim()
    }

    private fun normalise(text: String): String {
        val collapsed = text.trim().replace(WHITESPACE, " ")
        if (collapsed.isEmpty()) return ""
        return METASPACE + collapsed.replace(" ", METASPACE)
    }

    companion object {
        const val METASPACE = "\u2581"
        const val UNK = "<unk>"
        const val PAD = "<pad>"
        const val EOS = "</s>"
        const val BOS = "<s>"
        private val WHITESPACE = Regex("\\s+")
    }
}
