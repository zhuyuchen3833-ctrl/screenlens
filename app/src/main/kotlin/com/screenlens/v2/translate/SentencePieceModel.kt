package com.screenlens.v2.translate

class SentencePieceModel(
    val pieces: List<String>,
    val scores: FloatArray,
    val types: IntArray,
) {
    companion object {
        const val TYPE_NORMAL = 1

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
                        val len = reader.readVarint().toInt()
                        if (field == 1) readPiece(bytes, reader.position, len, pieces, scores, types)
                        reader.skip(len)
                    }
                    0 -> reader.readVarint()
                    5 -> reader.skip(4)
                    1 -> reader.skip(8)
                    else -> break
                }
            }
            return SentencePieceModel(pieces, scores.toFloatArray(), types.toIntArray())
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
                        if (field == 1) piece = String(bytes, reader.position, size, Charsets.UTF_8)
                        reader.skip(size)
                    }
                    5 -> if (field == 2) score = reader.readFloat32() else reader.skip(4)
                    0 -> {
                        val v = reader.readVarint()
                        if (field == 3) type = v.toInt()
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

internal class ProtoReader(
    private val bytes: ByteArray,
    start: Int,
    private val end: Int,
) {
    var position: Int = start
        private set
    val hasMore: Boolean get() = position < end

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (position < end) {
            val b = bytes[position++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) return result
        }
        return result
    }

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
