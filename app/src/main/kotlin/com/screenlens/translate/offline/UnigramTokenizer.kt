package com.screenlens.translate.offline

/**
 * SentencePiece's Unigram tokenizer, which is what OPUS-MT models use.
 *
 * **The ids come from `vocab.json`, not from the `.spm`.** Both files list the same pieces, but in
 * different orders: `.spm` holds SentencePiece's own ordering (where `</s>` is 2) while the ONNX
 * model's embedding table is indexed by Hugging Face's ordering (where `</s>` is 0). Feeding
 * SentencePiece numbers to a model expecting Hugging Face numbers produces confident, fluent output
 * about something else entirely - which is exactly what happened before this was noticed, and it is
 * not a failure mode that looks like a bug from the outside.
 *
 * The `.spm` is still needed, because it is the only place the Unigram *scores* live; those drive the
 * segmentation. So the two files are merged here into one table indexed the way the model expects.
 *
 * The pipeline is otherwise short, and the hardest part of a SentencePiece port is deliberately
 * absent: the published tokenizer declares `{"type": "Precompiled", "precompiled_charsmap": null}`,
 * so there is no compiled normalisation trie to reimplement.
 */
class UnigramTokenizer(
    model: SentencePieceModel,
    vocabulary: Map<String, Int>,
    /**
     * The model's own normaliser. Defaults to none, which is right for a model with a null charsmap
     * and wrong for one without - see [SentencePieceNormalizer].
     */
    private val normalizer: SentencePieceNormalizer = SentencePieceNormalizer.IDENTITY,
) {

    /** Piece ids and scores, re-indexed into the model's own numbering. */
    private val pieces: List<String>
    private val scores: FloatArray
    private val lookup: Map<String, Int>
    private val unknownId: Int

    val maxPieceLength: Int
    val size: Int get() = pieces.size

    init {
        var highest = -1
        for (value in vocabulary.values) if (value > highest) highest = value
        val count = highest + 1

        val pieceArray = arrayOfNulls<String>(count)
        val scoreArray = FloatArray(count)
        for (index in model.pieces.indices) {
            val id = vocabulary[model.pieces[index]] ?: continue
            if (id < 0 || id >= count) continue
            pieceArray[id] = model.pieces[index]
            scoreArray[id] = model.scores[index]
        }

        pieces = pieceArray.map { it ?: "" }
        scores = scoreArray
        lookup = HashMap(pieces.size * 2)
        for (id in pieces.indices) {
            val piece = pieces[id]
            if (piece.isNotEmpty() && !lookup.containsKey(piece)) lookup[piece] = id
        }
        unknownId = vocabulary["<unk>"] ?: 0

        var longest = 1
        for (piece in pieces) {
            val length = piece.codePointCount(0, piece.length)
            if (length > longest) longest = length
        }
        maxPieceLength = longest
    }

    /** Unigram scores are log-probabilities; anything unknown must lose to every real piece. */
    private val unknownPenalty: Float = (scores.minOrNull() ?: -20f) - 10f

    fun idOf(piece: String): Int = lookup[piece] ?: -1

    fun pieceAt(id: Int): String = if (id in pieces.indices) pieces[id] else "<out-of-range " + id + ">"

    fun encode(text: String): IntArray {
        val prepared = normalise(text)
        if (prepared.isEmpty()) return IntArray(0)

        val length = prepared.length
        val best = FloatArray(length + 1) { Float.NEGATIVE_INFINITY }
        val bestPiece = IntArray(length + 1) { -1 }
        val bestStart = IntArray(length + 1) { -1 }
        best[0] = 0f

        for (start in 0 until length) {
            if (best[start] == Float.NEGATIVE_INFINITY) continue

            var taken = false
            val furthest = minOf(length, start + maxPieceLength)
            var end = start + 1
            while (end <= furthest) {
                val id = lookup[prepared.substring(start, end)]
                if (id != null && id != unknownId) {
                    val candidate = best[start] + scores[id]
                    if (candidate > best[end]) {
                        best[end] = candidate
                        bestPiece[end] = id
                        bestStart[end] = start
                    }
                    taken = true
                }
                end++
            }

            // A character the model has never seen still has to go somewhere, or the whole sentence
            // would be unsegmentable. It becomes a single unknown token.
            if (!taken && best[start + 1] == Float.NEGATIVE_INFINITY) {
                best[start + 1] = best[start] + unknownPenalty
                bestPiece[start + 1] = unknownId
                bestStart[start + 1] = start
            }
        }

        if (bestPiece[length] < 0) return IntArray(0)

        val ids = ArrayList<Int>(length)
        var cursor = length
        while (cursor > 0) {
            ids.add(bestPiece[cursor])
            cursor = bestStart[cursor]
        }
        ids.reverse()
        return ids.toIntArray()
    }

    /**
     * Whitespace becomes the metaspace marker and a marker is prefixed, which is what the model's
     * WhitespaceSplit + Metaspace pre-tokenizer pair produces.
     */
    private fun normalise(text: String): String {
        val collapsed = normalizer.normalize(text)
        if (collapsed.isEmpty()) return ""
        return METASPACE + collapsed.replace(" ", METASPACE)
    }

    /** Turns ids back into text. Control and unknown pieces carry no content. */
    fun decode(ids: IntArray): String {
        val builder = StringBuilder()
        for (id in ids) {
            if (id < 0 || id >= pieces.size) continue
            val piece = pieces[id]
            if (piece.isEmpty() || piece == "<unk>" || piece == "<pad>") continue
            if (piece == "</s>" || piece == "<s>") continue
            builder.append(piece)
        }
        return builder.toString().replace(METASPACE, " ").trim()
    }

    companion object {
        const val METASPACE = "\u2581"

        /**
         * Reads a Hugging Face `vocab.json`: a flat object of piece to id.
         *
         * Parsed with the platform JSON reader rather than a hand-rolled scanner because the pieces
         * contain escapes, and getting an escape wrong would silently corrupt the vocabulary.
         */
        fun readVocabulary(json: String): Map<String, Int> {
            val root = org.json.JSONObject(json)
            val map = HashMap<String, Int>(root.length() * 2)
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = root.optInt(key, -1)
            }
            return map
        }
    }
}
