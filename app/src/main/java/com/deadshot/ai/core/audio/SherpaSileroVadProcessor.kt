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
 * consumers may safely pause, reset or close the processor.
 */
class SherpaSileroVadProcessor(
    modelPath: String,
    private val onProcessingError: (Throwable) -> Unit = {},
    private val onSpeechSegment: (FloatArray, Int) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)
    private val nativeLock = Any()
    private val vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelPath,
                threshold = 0.5f,
                minSilenceDuration = 0.35f,
                minSpeechDuration = 0.25f,
                windowSize = 512,
                maxSpeechDuration = 14.5f, // Keep a frame-sized margin under Whisper's 15-second hard input limit.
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
        onProcessingError = ::reportProcessingError,
        onClose = {
            synchronized(nativeLock) {
                runCatching { vad.reset() }
                runCatching { vad.release() }
            }
        }
    )

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || failed.get() || paused.get() ||
            sampleRate != SAMPLE_RATE || samples.isEmpty()
        ) return
        dispatcher.submit(samples)
    }

    private fun processFrame(samples: FloatArray, discontinuity: Boolean) {
        if (closed.get() || failed.get() || paused.get()) return
        val frameGeneration = generation.get()
        val segments = synchronized(nativeLock) {
            if (closed.get() || failed.get() || paused.get() || generation.get() != frameGeneration) return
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

        // A timeout or command reset can invalidate an in-flight frame while native
        // inference is running. Never publish segments from the previous generation.
        if (generation.get() != frameGeneration || paused.get()) return
        // A segment callback may pause/reset/close VAD; never hold its JNI lock.
        segments.forEach { segment ->
            if (!closed.get() && !failed.get() && !paused.get() &&
                generation.get() == frameGeneration
            ) {
                runCatching { onSpeechSegment(segment, SAMPLE_RATE) }
                    .onFailure(::reportProcessingError)
            }
        }
    }

    /** Stop accepting/processing frames while Whisper consumes the completed segment. */
    fun pause() {
        if (closed.get() || failed.get()) return
        paused.set(true)
        generation.incrementAndGet()
        dispatcher.clearPendingFrames()
    }

    /** Drop stale frames, reset native state, and resume for the next command. */
    fun resetAndResume() {
        if (closed.get() || failed.get()) return
        paused.set(true)
        generation.incrementAndGet()
        dispatcher.clearPendingFrames()
        synchronized(nativeLock) {
            if (!closed.get() && !failed.get()) runCatching { vad.reset() }
        }
        if (!closed.get() && !failed.get()) paused.set(false)
    }

    /** Reset without changing the current pause state. */
    fun reset() {
        if (closed.get() || failed.get()) return
        val wasPaused = paused.get()
        paused.set(true)
        generation.incrementAndGet()
        dispatcher.clearPendingFrames()
        synchronized(nativeLock) {
            if (!closed.get() && !failed.get()) runCatching { vad.reset() }
        }
        if (!wasPaused && !closed.get() && !failed.get()) paused.set(false)
    }

    private fun reportProcessingError(error: Throwable) {
        if (closed.get() || !failed.compareAndSet(false, true)) return
        paused.set(true)
        generation.incrementAndGet()
        dispatcher.clearPendingFrames()
        runCatching { onProcessingError(error) }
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
