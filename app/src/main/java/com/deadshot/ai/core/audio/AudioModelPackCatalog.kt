package com.deadshot.ai.core.audio

/**
 * Pinned model provenance for audio packs installed into app-private storage.
 *
 * CI bundles the wake-word, Whisper Tiny and Silero VAD model bytes into the APK;
 * the installer still verifies their exact size and SHA-256 before exposing a path.
 * Do not change URLs or hashes without updating AUDIO_MODEL_PACKS_AND_VERIFICATION.md
 * and reviewing the upstream licence/model card.
 */
data class VerifiedAudioAsset(
    val fileName: String,
    val url: String,
    val sizeBytes: Long?,
    val sha256: String?,
    val gitBlobSha1: String? = null,
)

data class AudioModelPack(
    val id: String,
    val displayName: String,
    val assets: List<VerifiedAudioAsset>,
    val language: String?,
    val requiresArchiveExtraction: Boolean = false,
)

object AudioModelPackCatalog {
    const val WAKE_WORD_ID = "wake-word-en-gigaspeech-2024-01-01"
    const val SOUND_TAGGING_ID = "sound-tagging-zipformer-int8-2024-04-15"
    const val SILERO_VAD_ID = "silero-vad-v4-16khz-sherpa"

    /**
     * The upstream archive is the authoritative install unit. SHA-256 is pinned
     * before extraction. The English model can detect the English phrase "Deadshot";
     * it is not a Bengali KWS model.
     */
    val wakeWord = AudioModelPack(
        id = WAKE_WORD_ID,
        displayName = "Deadshot Wake Word (English)",
        language = "en",
        requiresArchiveExtraction = true,
        assets = listOf(
            VerifiedAudioAsset(
                fileName = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2",
                sizeBytes = 17_626_723L,
                sha256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a",
            )
        )
    )

    /**
     * INT8 AudioSet tagging model pinned to an immutable Hugging Face revision.
     * Labels are fetched from the same immutable revision and validated by header
     * and row structure until their byte-level digest is recorded.
     */
    val environmentalSound = AudioModelPack(
        id = SOUND_TAGGING_ID,
        displayName = "Environmental Sound Detection (AudioSet INT8)",
        language = null,
        assets = listOf(
            VerifiedAudioAsset(
                fileName = "class_labels_indices.csv",
                url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/resolve/c24f9d0fdf7d0b8c0c4f9733aa0cac51fda10c95/class_labels_indices.csv",
                sizeBytes = null,
                sha256 = null,
                gitBlobSha1 = "3a2767e81114adecde59992cf6607f31c1862f4c",
            ),
            VerifiedAudioAsset(
                fileName = "model.int8.onnx",
                url = "https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/resolve/c24f9d0fdf7d0b8c0c4f9733aa0cac51fda10c95/model.int8.onnx",
                sizeBytes = 27_038_066L,
                sha256 = "69304b8a1b96bbe6b7d16c24079f0732c65faf3568a14cb82a8238c709afe76c",
            )
        )
    )

    /**
     * Official Sherpa-ONNX Silero VAD model for the 16 kHz CPU pipeline.
     * The exact release asset size and SHA-256 are pinned below.
     */
    val sileroVad = AudioModelPack(
        id = SILERO_VAD_ID,
        displayName = "Silero Voice Activity Detection (16 kHz)",
        language = null,
        assets = listOf(
            VerifiedAudioAsset(
                fileName = "silero_vad.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
                sizeBytes = 643_854L,
                sha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            )
        )
    )

    /** Event labels to surface as user-facing alerts; model scores remain probabilistic. */
    val monitoredSoundLabels = setOf(
        "Bark",
        "Dog",
        "Baby cry, infant cry",
        "Vehicle horn, car horn, honking",
        "Police car (siren)",
        "Ambulance (siren)",
        "Fire engine, fire truck (siren)",
        "Doorbell",
        "Knock",
        "Glass",
        "Shatter",
        "Breaking",
        "Smoke detector, smoke alarm",
        "Alarm",
    )

    fun find(id: String): AudioModelPack? = when (id) {
        WAKE_WORD_ID -> wakeWord
        SOUND_TAGGING_ID -> environmentalSound
        SILERO_VAD_ID -> sileroVad
        else -> null
    }
}
