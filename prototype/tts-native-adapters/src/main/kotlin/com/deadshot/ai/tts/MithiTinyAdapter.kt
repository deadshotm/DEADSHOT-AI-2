package com.deadshot.ai.tts

import java.io.File

/**
 * Mithi Tiny adapter boundary.
 *
 * Do not treat the published browser-demo ONNX graphs as an Android runtime
 * without auditing every graph's inputs, outputs, opset, dynamic dimensions,
 * tokenizer and cache protocol. The upstream Python path uses PyTorch and
 * safetensors; Android needs a separately validated native execution path.
 */
class MithiTinyAdapter(
    private val assetDirectory: String,
    private val backend: NativeTtsBackend?
) : OfflineTtsAdapter {
    override val modelId: String = "mithi-tiny"

    private val requiredFiles = setOf(
        "config.json",
        "chars.json",
        "decoder.safetensors",
        "voices.safetensors",
        "word_encoder.safetensors",
        "writer.safetensors",
        "onnx/decoder.onnx.gzasset",
        "onnx/reader.onnx.gzasset",
        "onnx/word_encoder.onnx.gzasset"
    )

    private val supportedLanguages = setOf(
        "bn", "en", "hi", "gu", "kn", "ml", "mr", "or", "pa", "ta", "te"
    )
    private val supportedVoices = setOf("satvik", "charvi")

    override suspend fun inspectAndInitialize(): TtsAdapterHealth {
        if (assetDirectory.isBlank()) return unavailable(
            TtsAdapterState.ASSETS_INCOMPLETE,
            "Private Mithi model directory is not configured."
        )
        val root = File(assetDirectory)
        val missing = requiredFiles.filterNot { File(root, it).isFile }
        if (missing.isNotEmpty()) return unavailable(
            TtsAdapterState.ASSETS_INCOMPLETE,
            "Mithi Tiny assets are incomplete: ${missing.joinToString()}."
        )
        if (backend == null) return unavailable(
            TtsAdapterState.NATIVE_RUNTIME_MISSING,
            "Android-native Mithi preprocessing/inference backend is not supplied. Browser-demo ONNX graphs are not assumed compatible."
        )
        val health = backend.initialize(
            assetDirectory,
            mapOf(
                "weights" to "safetensors",
                "tokenizer" to "spiece.model",
                "execution" to "android-native-verified",
                "output" to "pcm_s16le_24000_mono"
            )
        )
        check(health.modelId == modelId) { "Native backend returned a mismatched model identity." }
        return health
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): PcmSpeech {
        val language = request.languageTag.substringBefore('-').lowercase()
        require(language in supportedLanguages) { "Mithi Tiny does not advertise language '$language'." }
        require(request.voiceId.lowercase() in supportedVoices) {
            "Mithi Tiny voice must be satvik or charvi."
        }
        val active = backend ?: error("Mithi Tiny Android-native runtime is not installed.")
        val audio = active.synthesize(request.copy(languageTag = language, voiceId = request.voiceId.lowercase()))
        check(audio.sampleRateHz == 24_000 && audio.channels == 1) {
            "Mithi Tiny backend must return 24 kHz mono PCM."
        }
        return audio
    }

    override suspend fun release() {
        backend?.close()
    }

    private fun unavailable(state: TtsAdapterState, detail: String) = TtsAdapterHealth(
        modelId = modelId,
        state = state,
        detail = detail,
        supportedLanguages = supportedLanguages,
        supportedVoices = supportedVoices
    )
}
