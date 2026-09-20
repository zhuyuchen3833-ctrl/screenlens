package com.screenlens.translate.offline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs an OPUS-MT (Marian) model exported to ONNX, entirely on the device.
 *
 * **Why the non-merged decoder.** The published exports come in two shapes: a *merged* decoder that
 * accepts and returns past key/value tensors, and a plain one that recomputes the whole decoder pass
 * every step. The merged one is asymptotically much faster, but it means marshalling a dynamically
 * sized set of tensors across the JNI boundary on every token, and getting that subtly wrong produces
 * fluent-looking wrong output rather than an error. The plain decoder is a few lines and obviously
 * correct, so it is what v1 uses; the cost is quadratic in output length, which for a screen full of
 * short blocks is acceptable. Swapping it in later is a change to this class only.
 *
 * **Greedy, not beam search.** The model card suggests six beams. Greedy is used here because a phone
 * running this across a whole screen cannot afford six decoder passes per token, and because the
 * brief's quality bar for on-device output is "usable when offline", with the online engine remaining
 * the better answer whenever there is a network.
 */
class MarianOnnxTranslator(
    private val environment: OrtEnvironment,
    encoderPath: String,
    decoderPath: String,
    private val sourceTokenizer: UnigramTokenizer,
    private val targetTokenizer: UnigramTokenizer,
    private val configuration: MarianConfiguration = MarianConfiguration(),
) : Closeable {

    private val encoderSession: OrtSession =
        environment.createSession(encoderPath, OrtSession.SessionOptions())

    private val decoderSession: OrtSession =
        environment.createSession(decoderPath, OrtSession.SessionOptions())

    /** Raw output pieces from the most recent translation, for diagnostics. */
    var lastOutputPieces: String = ""
        private set

    /** The source ids actually fed to the encoder, including the appended end token. */
    var lastSourceIds: String = ""
        private set

    /** Summary of the encoder's output, to tell "the encoder produced nothing" from a later fault. */
    var lastEncoderStats: String = ""
        private set

    /** The decoder's own token ids, before being turned back into text. */
    var lastOutputIds: String = ""
        private set

    /** SentencePiece's own ids for the special pieces, resolved from the models themselves. */
    private val sourceEosId: Int by lazy {
        sourceTokenizer.idOf("</s>").takeIf { it >= 0 } ?: configuration.sourceEosTokenId
    }
    private val targetEosId: Int by lazy {
        targetTokenizer.idOf("</s>").takeIf { it >= 0 } ?: configuration.eosTokenId
    }
    private val targetPadId: Int by lazy {
        targetTokenizer.idOf("<pad>").takeIf { it >= 0 } ?: configuration.padTokenId
    }

    /** Reports the ids that were resolved, so a wrong special token is visible rather than guessed. */
    val resolvedTokenIds: String
        get() = "source_eos=" + sourceEosId + " target_eos=" + targetEosId +
            " target_pad=" + targetPadId + " decoder_start=" + configuration.decoderStartTokenId

    private val encoderInputIds: String by lazy { findInput(encoderSession, "input_ids") }
    private val encoderMask: String by lazy { findInput(encoderSession, "attention_mask") }
    private val decoderInputIds: String by lazy { findInput(decoderSession, "input_ids") }
    private val decoderMask: String by lazy { findInput(decoderSession, "encoder_attention_mask") }
    private val decoderHidden: String by lazy { findInput(decoderSession, "encoder_hidden_states") }
    private val decoderLogits: String by lazy { findOutput(decoderSession, "logits") }
    private val encoderOutput: String by lazy { encoderSession.outputNames.first() }

    /**
     * Fetches a result by output name.
     *
     * `Result.get(int)` is not usable across ONNX Runtime versions - in this one it yields an
     * `Optional`, and casting that to a tensor is a runtime failure the compiler cannot catch - so
     * outputs are looked up by name, which is stable and also fails loudly rather than silently
     * returning the wrong tensor.
     */
    private fun valueOf(result: OrtSession.Result, name: String): OnnxValue {
        for (entry in result) {
            if (entry.key == name) return entry.value
        }
        throw IllegalStateException("The model produced no output named " + name + ".")
    }

    fun translate(text: String): String {
        val encoded = sourceTokenizer.encode(text)
        if (encoded.isEmpty()) return ""

        // Marian appends the end-of-sequence id to the source before encoding. Without it the encoder
        // never sees where the sentence ends, and the decoder produces fluent-looking output about
        // nothing in particular - which is exactly what happened before this line existed.
        val sourceIds = encoded + sourceEosId
        lastSourceIds = sourceIds.joinToString(" ")

        val hidden = runEncoder(sourceIds)
        try {
            val outputIds = runDecoder(hidden, sourceIds.size)
            lastOutputIds = outputIds.joinToString(" ")
            lastOutputPieces = outputIds.joinToString(" ") { targetTokenizer.pieceAt(it) }
            return targetTokenizer.decode(outputIds)
        } finally {
            hidden.close()
        }
    }

    private fun runEncoder(ids: IntArray): OnnxTensor {
        val shape = longArrayOf(1L, ids.size.toLong())
        val inputIds = OnnxTensor.createTensor(environment, LongBuffer.wrap(toLongs(ids)), shape)
        val mask = OnnxTensor.createTensor(environment, LongBuffer.wrap(LongArray(ids.size) { 1L }), shape)
        try {
            encoderSession.run(mapOf(encoderInputIds to inputIds, encoderMask to mask)).use { result ->
                val tensor = valueOf(result, encoderOutput) as OnnxTensor
                // The result owns the underlying buffer and closes it, so the values are copied into a
                // tensor this class owns before the result goes out of scope.
                val info = tensor.info as TensorInfo
                val buffer = tensor.floatBuffer
                val copy = FloatArray(buffer.remaining())
                buffer.get(copy)

                var lowest = Float.MAX_VALUE
                var highest = Float.NEGATIVE_INFINITY
                var total = 0.0
                for (value in copy) {
                    if (value < lowest) lowest = value
                    if (value > highest) highest = value
                    total += value
                }
                lastEncoderStats = "count=" + copy.size.toString() +
                    " shape=" + info.shape.joinToString("x") +
                    " min=" + lowest.toString() +
                    " max=" + highest.toString() +
                    " mean=" + (total / copy.size.coerceAtLeast(1)).toString()

                return OnnxTensor.createTensor(environment, FloatBuffer.wrap(copy), info.shape)
            }
        } finally {
            inputIds.close()
            mask.close()
        }
    }

    private fun runDecoder(encoderHidden: OnnxTensor, sourceLength: Int): IntArray {
        val encoderMaskTensor = OnnxTensor.createTensor(
            environment,
            LongBuffer.wrap(LongArray(sourceLength) { 1L }),
            longArrayOf(1L, sourceLength.toLong()),
        )

        val produced = ArrayList<Int>(32)
        val decoderInput = ArrayList<Long>(32)
        decoderInput.add(configuration.decoderStartTokenId.toLong())

        try {
            var step = 0
            while (step < configuration.maxNewTokens) {
                val ids = decoderInput.toLongArray()
                val inputIds = OnnxTensor.createTensor(
                    environment,
                    LongBuffer.wrap(ids),
                    longArrayOf(1L, ids.size.toLong()),
                )
                try {
                    var next = -1
                    decoderSession.run(
                        mapOf(
                            decoderInputIds to inputIds,
                            decoderMask to encoderMaskTensor,
                            decoderHidden to encoderHidden,
                        ),
                    ).use { result ->
                        next = selectNextToken(
                            valueOf(result, decoderLogits) as OnnxTensor,
                            produced,
                        )
                    }

                    if (next == targetEosId || next < 0) break
                    // The pad id is also the decoder start id in Marian, so emitting it would end the
                    // sequence as surely as the end token; the model card forbids it outright.
                    if (next == targetPadId) break

                    produced.add(next)
                    decoderInput.add(next.toLong())
                    step++
                } finally {
                    inputIds.close()
                }
            }
        } finally {
            encoderMaskTensor.close()
        }

        return produced.toIntArray()
    }

    /**
     * Picks the next token, refusing one that would repeat a three-token sequence already produced.
     *
     * Greedy decoding on these models degenerates into loops - "Example Domain" came back as
     * 示例示例示例域域域 - because once a token follows itself the model keeps preferring it. Forbidding a
     * repeat of any trigram already seen is the standard cheap remedy, and it costs one scan of the
     * generated ids rather than the six decoder passes per token that beam search would need.
     */
    private fun selectNextToken(logits: OnnxTensor, produced: List<Int>): Int {
        val banned = bannedNextTokens(produced)
        val alreadySeen = HashSet<Int>(produced)
        val info = logits.info as TensorInfo
        val shape = info.shape
        if (shape.size < 3) return -1
        val sequence = shape[1].toInt()
        val vocabulary = shape[2].toInt()
        if (sequence <= 0 || vocabulary <= 0) return -1

        val buffer = logits.floatBuffer
        val offset = (sequence - 1) * vocabulary
        if (offset < 0 || offset + vocabulary > buffer.limit()) return -1

        var bestId = -1
        var bestValue = Float.NEGATIVE_INFINITY
        var fallbackId = -1
        var fallbackValue = Float.NEGATIVE_INFINITY
        @Suppress("UNUSED_EXPRESSION")
        for (token in 0 until vocabulary) {
            // A mild repetition penalty, as Hugging Face's generate applies by default. Greedy
            // decoding on these models repeats a token it has just chosen - "Example Domain" came out
            // as 示例域域 - and discounting what has already appeared removes most of it without the
            // hard exclusion that would ban legitimate repetition.
            val raw = buffer.get(offset + token)
            val value = if (alreadySeen.contains(token)) {
                if (raw > 0f) raw / REPETITION_PENALTY else raw * REPETITION_PENALTY
            } else {
                raw
            }
            if (banned != null && banned.contains(token)) {
                if (value > fallbackValue) {
                    fallbackValue = value
                    fallbackId = token
                }
                continue
            }
            if (value > bestValue) {
                bestValue = value
                bestId = token
            }
        }
        // If every token is banned the constraint has gone too far; fall back rather than stall.
        return if (bestId >= 0) bestId else fallbackId
    }

    private companion object {
        const val REPETITION_PENALTY = 1.3f
    }

    private fun bannedNextTokens(produced: List<Int>): Set<Int>? {
        if (produced.size < 3) return null
        val first = produced[produced.size - 2]
        val second = produced[produced.size - 1]
        var banned: MutableSet<Int>? = null
        for (index in 0..produced.size - 3) {
            if (produced[index] == first && produced[index + 1] == second) {
                if (banned == null) banned = HashSet()
                banned.add(produced[index + 2])
            }
        }
        return banned
    }

    /**
     * Reads the highest-scoring token at the last sequence position.
     *
     * Logits arrive as [1, sequence, vocabulary] in row-major order, so the last position's scores
     * start at (sequence - 1) * vocabulary. Only that slice is scanned.
     */
    private fun argMaxLastPosition(logits: OnnxTensor): Int {
        val info = logits.info as TensorInfo
        val shape = info.shape
        if (shape.size < 3) return -1
        val sequence = shape[1].toInt()
        val vocabulary = shape[2].toInt()
        if (sequence <= 0 || vocabulary <= 0) return -1

        val buffer = logits.floatBuffer
        val offset = (sequence - 1) * vocabulary
        if (offset < 0 || offset + vocabulary > buffer.limit()) return -1

        var bestId = -1
        var bestValue = Float.NEGATIVE_INFINITY
        for (token in 0 until vocabulary) {
            val value = buffer.get(offset + token)
            if (value > bestValue) {
                bestValue = value
                bestId = token
            }
        }
        return bestId
    }

    private fun findInput(session: OrtSession, fragment: String): String =
        session.inputNames.firstOrNull { it.contains(fragment, ignoreCase = true) }
            ?: session.inputNames.first()

    private fun findOutput(session: OrtSession, fragment: String): String =
        session.outputNames.firstOrNull { it.contains(fragment, ignoreCase = true) }
            ?: session.outputNames.first()

    private fun toLongs(values: IntArray): LongArray {
        val result = LongArray(values.size)
        for (index in values.indices) result[index] = values[index].toLong()
        return result
    }

    override fun close() {
        runCatching { encoderSession.close() }
        runCatching { decoderSession.close() }
    }
}

/** The generation settings that matter, taken from the model's published `config.json`. */
data class MarianConfiguration(
    val decoderStartTokenId: Int = 65000,
    val eosTokenId: Int = 0,
    val padTokenId: Int = 65000,
    /** Appended to the encoded source, as Marian's own tokeniser does. */
    val sourceEosTokenId: Int = 0,
    val maxNewTokens: Int = 256,
)
