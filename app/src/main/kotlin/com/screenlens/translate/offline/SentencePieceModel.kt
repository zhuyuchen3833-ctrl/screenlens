package com.screenlens.translate.offline

/**
 * The pieces and scores of a SentencePiece model, read straight from the `.spm` file.
 *
 * OPUS-MT ships a separate model for each side of the translation - `source.spm` to encode the input
 * and `target.spm` to decode the output - and they have different vocabularies. Both are used.
 *
 * The file is a protobuf, and only a small part of it is needed:
 *
 *     ModelProto     { repeated SentencePiece pieces = 1; NormalizerSpec normalizer_spec = 3; ... }
 *     SentencePiece  { string piece = 1; float score = 2; Type type = 3; }
 *
 * Reading it directly avoids a conversion step and a Python toolchain, and the alternative - parsing
 * the 6 MB `tokenizer.json` - would allocate far more on a phone for the same two arrays.
 */
class SentencePieceModel(
    val pieces: List<String>,
    val scores: FloatArray,
    val types: IntArray,
) {
    val size: Int get() = pieces.size

    /** Longest piece in characters, used to bound the segmentation search. */
    val maxPieceLength: Int by lazy {
        var longest = 1
        for (piece in pieces) {
            val length = piece.codePointCount(0, piece.length)
            if (length > longest) longest = length
        }
        longest
    }

    fun indexOf(piece: String): Int = lookup[piece] ?: UNKNOWN_ID

    private val lookup: Map<String, Int> by lazy {
        val map = HashMap<String, Int>(pieces.size * 2)
        for (index in pieces.indices) {
            // First occurrence wins, matching SentencePiece's own behaviour on duplicate pieces.
            if (!map.containsKey(pieces[index])) map[pieces[index]] = index
        }
        map
    }

    companion object {
        const val TYPE_NORMAL = 1
        const val TYPE_UNKNOWN = 2
        const val TYPE_CONTROL = 3
        const val TYPE_USER_DEFINED = 4
        const val TYPE_UNUSED = 5
        const val TYPE_BYTE = 6

        /** SentencePiece reserves id 0 for <unk> in a bare model; Marian overrides the specials. */
        const val UNKNOWN_ID = 0

        fun parse(bytes: ByteArray): SentencePieceModel {
            val pieces = ArrayList<String>(32000)
            val scores = ArrayList<Float>(32000)
            val types = ArrayList<Int>(32000)

            val reader = ProtoReader(bytes, 0, bytes.size)
            while (reader.hasMore) {
                val key = reader.readVarint()
                val field = (key ushr 3).toInt()
                when ((key and 7L).toInt()) {
                    2 -> {
                        val length = reader.readVarint().toInt()
                        if (field == 1) {
                            readPiece(bytes, reader.position, length, pieces, scores, types)
                        }
                        reader.skip(length)
                    }
                    0 -> reader.readVarint()
                    5 -> reader.skip(4)
                    1 -> reader.skip(8)
                    else -> break
                }
            }

            return SentencePieceModel(
                pieces = pieces,
                scores = scores.toFloatArray(),
                types = types.toIntArray(),
            )
        }

        private fun readPiece(
            bytes: ByteArray,
            offset: Int,
            length: Int,
            pieces: MutableList<String>,
            scores: MutableList<Float>,
            types: MutableList<Int>,
        ) {
            var piece = ""
            var score = 0f
            var type = TYPE_NORMAL

            val reader = ProtoReader(bytes, offset, offset + length)
            while (reader.hasMore) {
                val key = reader.readVarint()
                val field = (key ushr 3).toInt()
                when ((key and 7L).toInt()) {
                    2 -> {
                        val size = reader.readVarint().toInt()
                        if (field == 1) {
                            piece = String(bytes, reader.position, size, Charsets.UTF_8)
                        }
                        reader.skip(size)
                    }
                    5 -> if (field == 2) score = reader.readFloat32() else reader.skip(4)
                    0 -> {
                        val value = reader.readVarint()
                        if (field == 3) type = value.toInt()
                    }
                    1 -> reader.skip(8)
                    else -> break
                }
            }

            pieces.add(piece)
            scores.add(score)
            types.add(type)
        }
    }
}

/** Minimal protobuf wire-format reader, bounded to a byte range. */
internal class ProtoReader(
    private val bytes: ByteArray,
    private val start: Int,
    private val end: Int,
) {
    var position: Int = start
        private set

    constructor(bytes: ByteArray) : this(bytes, 0, bytes.size)

    val hasMore: Boolean get() = position < end

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (position < end) {
            val byte = bytes[position++].toInt() and 0xFF
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result
            shift += 7
            if (shift > 63) return result
        }
        return result
    }

    /** Protobuf floats are 32-bit little-endian, which is neither the JVM default nor obvious. */
    fun readFloat32(): Float {
        if (position + 4 > end) {
            position = end
            return 0f
        }
        val bits = (bytes[position].toInt() and 0xFF) or
            ((bytes[position + 1].toInt() and 0xFF) shl 8) or
            ((bytes[position + 2].toInt() and 0xFF) shl 16) or
            ((bytes[position + 3].toInt() and 0xFF) shl 24)
        position += 4
        return Float.fromBits(bits)
    }

    fun skip(count: Int) {
        position = (position + count).coerceAtMost(end)
    }
}
