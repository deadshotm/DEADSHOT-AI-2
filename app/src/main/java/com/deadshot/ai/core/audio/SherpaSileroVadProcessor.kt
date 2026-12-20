package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional Sherpa Silero VAD adapter. Do not enable until the verified model is installed.
 *
 * Native VAD processing runs on a bounded serial worker, not on AudioRecord's
 * capture thread. Callbacks are emitted after the native lock is released so
 * consumers may safely reset or close the processor.
 */
class SherpaSileroVadProcessor(
    modelPath: String,
    private val onProcessingError: (Throwable) -> Unit = {},
    private val onSpeechSegment: (FloatArray, Int) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val nativeLock = Any()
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
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
    )

    private val dispatcher = BoundedAudioFrameDispatcher(
        maxQueuedFrames = MAX_QUEUED_FRAMES,
        processFrame = ::processFrame,
        onProcessingError = { error ->
            if (!closed.get()) runCatching { onProcessingError(error) }
        },
        onClose = {
            synchronized(nativeLock) {
                runCatching { vad.reset() }
                runCatching { vad.release() }
            }
        }
    )

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return
        dispatcher.submit(samples)
    }

    private fun processFrame(samples: FloatArray, discontinuity: Boolean) {
        if (closed.get()) return
        val segments = synchronized(nativeLock) {
            if (closed.get()) return
            if (discontinuity) vad.reset()
            vad.acceptWaveform(samples)
            val ready = ArrayList<FloatArray>()
            while (!vad.empty()) {
                val segment = vad.front()
                if (segment.samples.isNotEmpty()) ready += segment.samples.copyOf()
                vad.pop()
            }
            ready
        }

        // Never call application code while holding the native VAD lock.
        segments.forEach { segment ->
            if (!closed.get()) {
                runCatching { onSpeechSegment(segment, SAMPLE_RATE) }
                    .onFailure { error -> runCatching { onProcessingError(error) } }
            }
        }
    }

    fun reset() {
        if (!closed.get()) synchronized(nativeLock) {
            if (!closed.get()) runCatching { vad.reset() }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            // Release native VAD state after any in-flight acceptWaveform call.
            dispatcher.close()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MAX_QUEUED_FRAMES = 6 // 600 ms at the shared 100 ms capture cadence.
    }
}
