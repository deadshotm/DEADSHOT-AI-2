package com.deadshot.ai.tts

/**
 * Preparation-only API for native offline TTS engines.
 *
 * This prototype is intentionally outside app/src/main and is not wired into
 * the production APK. A backend must be supplied and verified before an
 * adapter can report READY or produce audio.
 */
enum class TtsAdapterState {
    NOT_INSTALLED,
    ASSETS_INCOMPLETE,
    NATIVE_RUNTIME_MISSING,
    READY,
    FAILED
}

data class TtsAdapterHealth(
    val modelId: String,
    val state: TtsAdapterState,
    val detail: String,
    val supportedLanguages: Set<String>,
    val supportedVoices: Set<String>,
    val sampleRateHz: Int? = null
)

data class TtsSynthesisRequest(
    val text: String,
    val languageTag: String,
    val voiceId: String,
    val speed: Float = 1.0f
) {
    init {
        require(text.isNotBlank()) { "TTS text must not be blank." }
        require(text.length <= 20_000) { "TTS request exceeds the safe prototype limit." }
        require(languageTag.isNotBlank()) { "A BCP-47 language tag is required." }
        require(speed in 0.75f..1.25f) { "TTS speed must be between 0.75x and 1.25x." }
    }
}

data class PcmSpeech(
    val samples: ShortArray,
    val sampleRateHz: Int,
    val channels: Int,
    val voiceId: String
) {
    init {
        require(samples.isNotEmpty()) { "Native TTS returned empty PCM." }
        require(sampleRateHz in 8_000..48_000) { "Unsupported PCM sample rate." }
        require(channels == 1) { "Only mono speech is accepted by this prototype." }
    }
}

/** Native bridge contract. No implementation is included until the model IO is verified. */
interface NativeTtsBackend {
    val backendId: String
    suspend fun initialize(modelDirectory: String, options: Map<String, String>): TtsAdapterHealth
    suspend fun synthesize(request: TtsSynthesisRequest): PcmSpeech
    suspend fun close()
}

interface OfflineTtsAdapter {
    val modelId: String
    suspend fun inspectAndInitialize(): TtsAdapterHealth
    suspend fun synthesize(request: TtsSynthesisRequest): PcmSpeech
    suspend fun release()
}
