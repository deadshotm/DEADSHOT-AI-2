package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationWhisperConfig
import java.io.Closeable

/** Optional local language identification using the already-installed Whisper encoder/decoder. */
class SherpaWhisperLanguageIdentifier(
    encoderPath: String,
    decoderPath: String,
) : Closeable {
    private val identifier = SpokenLanguageIdentification(
        config = SpokenLanguageIdentificationConfig(
            whisper = SpokenLanguageIdentificationWhisperConfig(
                encoder = encoderPath,
                decoder = decoderPath,
            ),
            numThreads = 1,
            debug = false,
            provider = "cpu",
        )
    )

    @Synchronized fun identify(samples: FloatArray): String {
        require(samples.size >= 8_000) { "At least 0.5 seconds of audio is required." }
        val stream = identifier.createStream()
        return try {
            stream.acceptWaveform(samples, 16_000)
            identifier.compute(stream).trim()
        } finally {
            stream.release()
        }
    }

    override fun close() = identifier.release()
}
