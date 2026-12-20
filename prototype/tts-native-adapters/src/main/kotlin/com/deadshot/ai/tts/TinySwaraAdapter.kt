package com.deadshot.ai.tts

import java.io.File

/**
 * Bengali Tiny-Swara adapter boundary.
 *
 * The production implementation must provide:
 *  - eSpeak-NG Bengali and en-us IPA phonemization;
 *  - the model's patched tiny_voca/text.py behavior ported to Android;
 *  - config/inventory/lexicon token mapping and fallback rules;
 *  - the pinned INT8 ONNX graph with verified input/output tensor names;
 *  - the source-filter waveform synthesis and 24 kHz mono PCM output.
 */
class TinySwaraAdapter(
    private val assetDirectory: String,
    private val backend: NativeTtsBackend?
) : OfflineTtsAdapter {
    override val modelId: String = "tiny-swara"

    private val requiredFiles = setOf(
        "config.json",
        "inventory.json",
        "lexicon.json",
        "onnx/tiny-swara-int8.onnx"
    )

    override suspend fun inspectAndInitialize(): TtsAdapterHealth {
        if (assetDirectory.isBlank()) return unavailable(TtsAdapterState.ASSETS_INCOMPLETE, "Private model directory is not configured.")
        val root = File(assetDirectory)
        val missing = requiredFiles.filterNot { File(root, it).isFile }
        if (missing.isNotEmpty()) return unavailable(
            TtsAdapterState.ASSETS_INCOMPLETE,
            "Tiny-Swara assets are incomplete: ${missing.joinToString()}."
        )
        if (backend == null) return unavailable(
            TtsAdapterState.NATIVE_RUNTIME_MISSING,
            "Native bridge is not supplied: eSpeak-NG Bengali IPA frontend + ONNX Runtime + waveform synthesis are still required."
        )
        val health = backend.initialize(
            assetDirectory,
            mapOf(
                "phonemizer" to "espeak-ng",
                "phonemizer_voices" to "bn,en-us",
                "model" to "onnx/tiny-swara-int8.onnx",
                "output" to "pcm_s16le_24000_mono"
            )
        )
        check(health.modelId == modelId) { "Native backend returned a mismatched model identity." }
        return health
    }

    override suspend fun synthesize(request: TtsSynthesisRequest): PcmSpeech {
        require(request.languageTag.startsWith("bn", ignoreCase = true)) {
            "Tiny-Swara is a Bengali model; route other languages to a separate adapter."
        }
        require(request.voiceId == "BF" || request.voiceId == "BM") {
            "Tiny-Swara voice must be BF or BM."
        }
        val active = backend ?: error("Tiny-Swara native runtime is not installed.")
        val audio = active.synthesize(request)
        check(audio.sampleRateHz == 24_000 && audio.channels == 1) {
            "Tiny-Swara backend must return 24 kHz mono PCM."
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
        supportedLanguages = setOf("bn"),
        supportedVoices = setOf("BF", "BM")
    )
}
