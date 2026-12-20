package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional Sherpa Silero VAD adapter. Do not enable until the verified model is installed.
 * Speech callbacks are invoked only after the native VAD lock is released, so callbacks
 * may safely reset or close the processor without re-entering a native processing call.
 */
class SherpaSileroVadProcessor(
    modelPath: String,
    private val onSpeechSegment: (FloatArray, Int) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelPath,
                threshold = 0.5f,
                minSilenceDuration = 0.35f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 12.0f,
            ),
            sampleRate = 16_000,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
    )

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != 16_000 || samples.isEmpty()) return
        val segments = synchronized(this) {
            if (closed.get()) return
            vad.acceptWaveform(samples)
            val ready = ArrayList<FloatArray>()
            while (!vad.empty()) {
                val segment = vad.front()
                if (segment.samples.isNotEmpty()) ready += segment.samples.copyOf()
                vad.pop()
            }
            ready
        }
        // Never call application code while holding the native VAD monitor.
        segments.forEach { segment ->
            if (!closed.get()) onSpeechSegment(segment, 16_000)
        }
    }

    @Synchronized
    fun reset() {
        if (!closed.get()) runCatching { vad.reset() }
    }

    @Synchronized
    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { vad.reset() }
            runCatching { vad.release() }
        }
    }
}
