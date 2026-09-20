package com.screenlens.translate

import ai.onnxruntime.OrtEnvironment
import android.os.SystemClock
import com.screenlens.translate.offline.MarianConfiguration
import com.screenlens.translate.offline.MarianOnnxTranslator
import com.screenlens.translate.offline.SentencePieceModel
import com.screenlens.translate.offline.UnigramTokenizer
import com.screenlens.translate.pack.PackDescriptor
import com.screenlens.translate.pack.PackState
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Offline translation from a downloaded model pack, running entirely on the device.
 *
 * The pack holds an OPUS-MT model exported to ONNX plus the two SentencePiece models that tokenise
 * its input and output. Nothing here touches the network: this is what satisfies the brief's hard
 * constraint 3, and it is the engine that must work with the radio off.
 *
 * **Files are located by shape, not by hard-coded name.** The pack manifest names its own files, so
 * the engine looks for whatever file in the pack ends in `.onnx` and mentions "encoder", and so on.
 * A manifest that renames a file therefore keeps working, and a missing one produces a specific
 * message instead of a load failure deep inside ONNX Runtime.
 *
 * **Sessions are kept open.** Loading these models costs seconds and hundreds of megabytes, so the
 * loaded pair is cached per pack and only rebuilt when a different pack is asked for. Sessions are
 * not thread-safe, so inference is serialised on a single thread.
 */
class OfflineTranslationEngine(
    private val findPack: (sourceLanguage: String, targetLanguage: String) -> PackDescriptor?,
    private val stateOf: (PackDescriptor) -> PackState,
    private val fileOf: (PackDescriptor, String) -> File,
    private val anyCompletePack: () -> Boolean = { false },
) : TranslationEngine {

    override val id: String = ID

    override val badge: EngineBadge = EngineBadge.OFFLINE_PACK

    override fun isAvailable(): Boolean = anyCompletePack()

    override fun unavailableReason(): String =
        "No offline pack is installed. Download one from the model pack section to translate " +
            "without a network."

    /** Everything the last translation can report about itself, for the debug self-test. */
    val lastDiagnostics: String
        get() = translator?.let {
            it.resolvedTokenIds + "\n" +
                "source_ids = " + it.lastSourceIds + "\n" +
                "encoder = " + it.lastEncoderStats + "\n" +
                "output_ids = " + it.lastOutputIds + "\n" +
                "output_pieces = " + it.lastOutputPieces + "\n"
        } ?: "no translator loaded"

    private var loadedPackId: String? = null
    private var translator: MarianOnnxTranslator? = null
    private var environment: OrtEnvironment? = null

    override fun translate(
        request: TranslationRequest,
        onDelta: (String) -> Unit,
        callback: (TranslationOutcome) -> Unit,
    ) {
        val pair = request.sourceLanguage + " -> " + request.targetLanguage
        val pack = findPack(request.sourceLanguage, request.targetLanguage)
        if (pack == null) {
            callback(
                TranslationOutcome.Failure(
                    TranslationFailure.NO_PACK,
                    "No offline pack declares " + pair + ".",
                ),
            )
            return
        }
        if (stateOf(pack) != PackState.COMPLETE) {
            callback(
                TranslationOutcome.Failure(
                    TranslationFailure.NO_PACK,
                    "The pack for " + pair + " is not fully downloaded and verified.",
                ),
            )
            return
        }

        executor.execute {
            val started = SystemClock.elapsedRealtime()
            val outcome = try {
                val engine = translatorFor(pack)
                val translated = engine.translate(request.text)
                if (translated.isBlank()) {
                    TranslationOutcome.Failure(
                        TranslationFailure.ENGINE_ERROR,
                        "The offline model produced no output for this text.",
                    )
                } else {
                    TranslationOutcome.Success(
                        TranslationResult(
                            translatedText = translated,
                            badge = EngineBadge.OFFLINE_PACK,
                            engineId = ID,
                            engineLabel = "OPUS-MT " + request.sourceLanguage + "-" +
                                request.targetLanguage,
                            latencyMs = SystemClock.elapsedRealtime() - started,
                        ),
                    )
                }
            } catch (t: Throwable) {
                TranslationOutcome.Failure(
                    TranslationFailure.ENGINE_ERROR,
                    "Offline translation failed: " + (t.message ?: t.toString()),
                )
            }
            callback(outcome)
        }
    }

    /**
     * Blocking form, for callers already on a worker thread that need results in order.
     *
     * Translating a screen means many blocks, and the block-to-translation correspondence has to be
     * exact; a chain of callbacks makes that harder to read than a loop does.
     */
    fun translateBlocking(request: TranslationRequest): TranslationOutcome {
        val latch = java.util.concurrent.CountDownLatch(1)
        var outcome: TranslationOutcome? = null
        translate(request) {
            outcome = it
            latch.countDown()
        }
        latch.await()
        return outcome
            ?: TranslationOutcome.Failure(
                TranslationFailure.ENGINE_ERROR,
                "The offline engine produced no result.",
            )
    }

    @Synchronized
    private fun translatorFor(pack: PackDescriptor): MarianOnnxTranslator {
        translator?.let { if (loadedPackId == pack.id) return it }
        translator?.let { runCatching { it.close() } }
        translator = null
        loadedPackId = null

        val encoderName = pick(pack) { it.endsWith(".onnx") && it.contains("encoder") }
            ?: throw IllegalStateException("The pack has no encoder .onnx file.")
        val decoderName = pick(pack) { it.endsWith(".onnx") && it.contains("decoder") }
            ?: throw IllegalStateException("The pack has no decoder .onnx file.")
        val sourceName = pick(pack) { it.endsWith("source.spm") || it == "source.spm" }
            ?: throw IllegalStateException("The pack has no source.spm.")
        val targetName = pick(pack) { it.endsWith("target.spm") || it == "target.spm" }
            ?: throw IllegalStateException("The pack has no target.spm.")

        val encoderFile = requireFile(pack, encoderName)
        val decoderFile = requireFile(pack, decoderName)

        // One vocabulary for both sides: the model card declares
        // share_encoder_decoder_embeddings, so the encoder and decoder are indexed by the same table.
        // The .spm files supply the scores, vocab.json supplies the ids the model actually uses.
        val vocabName = pick(pack) { it == "vocab.json" || it.endsWith("/vocab.json") }
            ?: throw IllegalStateException("The pack has no vocab.json.")
        val vocabulary = UnigramTokenizer.readVocabulary(requireFile(pack, vocabName).readText())

        // A pack that ships an exception table declares that its model normalises; one that does not
        // declares a null charsmap. Applying NFKC to a model that never had it would corrupt its
        // input, so the file's presence is what decides.
        val normalizerName = pick(pack) { it.endsWith("nfkc_exceptions.tsv") }
        val normalizer = if (normalizerName == null) {
            com.screenlens.translate.offline.SentencePieceNormalizer.IDENTITY
        } else {
            com.screenlens.translate.offline.SentencePieceNormalizer.parse(
                requireFile(pack, normalizerName).readText(),
            )
        }

        val source = UnigramTokenizer(
            SentencePieceModel.parse(requireFile(pack, sourceName).readBytes()),
            vocabulary,
            normalizer,
        )
        val target = UnigramTokenizer(
            SentencePieceModel.parse(requireFile(pack, targetName).readBytes()),
            vocabulary,
            normalizer,
        )

        val ortEnvironment = environment ?: OrtEnvironment.getEnvironment().also { environment = it }
        val created = MarianOnnxTranslator(
            environment = ortEnvironment,
            encoderPath = encoderFile.absolutePath,
            decoderPath = decoderFile.absolutePath,
            sourceTokenizer = source,
            targetTokenizer = target,
            configuration = readConfiguration(pack),
        )
        translator = created
        loadedPackId = pack.id
        return created
    }

    private fun requireFile(pack: PackDescriptor, name: String): File {
        val file = fileOf(pack, name)
        if (!file.isFile) {
            throw IllegalStateException("The pack is missing " + name + " on disk.")
        }
        return file
    }

    /** Generation settings come from the pack's own config.json when it ships one. */
    private fun readConfiguration(pack: PackDescriptor): MarianConfiguration {
        val name = pick(pack) { it == "config.json" || it.endsWith("/config.json") } ?: return MarianConfiguration()
        return runCatching {
            val json = JSONObject(fileOf(pack, name).readText())
            MarianConfiguration(
                decoderStartTokenId = json.optInt("decoder_start_token_id", 65000),
                eosTokenId = json.optInt("eos_token_id", 0),
                padTokenId = json.optInt("pad_token_id", 65000),
            )
        }.getOrDefault(MarianConfiguration())
    }

    private fun pick(pack: PackDescriptor, predicate: (String) -> Boolean): String? =
        pack.files.firstOrNull { predicate(it.name.lowercase()) }?.name

    companion object {
        const val ID = "offline_opus_mt"

        private val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "offline-translate").apply { isDaemon = true }
        }
    }
}
