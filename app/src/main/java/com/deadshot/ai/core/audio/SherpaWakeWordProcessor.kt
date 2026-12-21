package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sherpa-ONNX streaming keyword spotter adapter.
 *
 * AudioRecord publishes 100 ms frames on its real-time capture thread. Inference
 * is serialized on a dedicated worker, but frames are now buffered instead of
 * being silently discarded whenever a previous decode is still running.
 */
class SherpaWakeWordProcessor(
    modelConfig: OnlineModelConfig,
    keywordsFile: String,
    private val threshold: Float = 0.25f,
    private val onWakeWord: (String) -> Unit,
    private val onInferenceError: (Throwable) -> Unit = {},
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val frameLock = Any()
    private val frameBuffer = WakeWordFrameBuffer(MAX_QUEUED_FRAMES)
    private var drainScheduled = false

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Deadshot-WakeWord").apply { priority = Thread.NORM_PRIORITY }
    }

    private val spotter = KeywordSpotter(
        config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
            keywordsFile = keywordsFile,
            keywordsThreshold = threshold,
        )
    )
    // The validated model keyword file supplies BPE pieces; it is not raw "DEADSHOT".
    private val stream: OnlineStream = spotter.createStream()

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return

        var scheduleDrain = false
        synchronized(frameLock) {
            if (closed.get()) return
            frameBuffer.offer(samples)
            if (!drainScheduled) {
                drainScheduled = true
                scheduleDrain = true
            }
        }

        if (scheduleDrain) {
            try {
                executor.execute { drainQueuedFrames() }
            } catch (_: RejectedExecutionException) {
                synchronized(frameLock) {
                    frameBuffer.discardPending()
                    drainScheduled = false
                }
            }
        }
    }

    /**
     * One worker drains every accepted frame in order. If the bounded queue
     * overflowed, the buffer marks the next frame so the recognizer starts a
     * fresh stream rather than decoding audio with a missing middle section.
     */
    private fun drainQueuedFrames() {
        while (!closed.get()) {
            val queued = synchronized(frameLock) {
                val next = frameBuffer.poll()
                if (next == null) drainScheduled = false
                next
            } ?: return

            if (closed.get()) return

            try {
                if (queued.resetRecognizerBefore) spotter.reset(stream)
                stream.acceptWaveform(queued.samples, SAMPLE_RATE)

                while (!closed.get() && spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val keyword = spotter.getResult(stream).keyword
                    if (keyword.isNotBlank()) {
                        // Switch the coordinator to command capture before more live
                        // frames arrive. Do not feed queued post-wake command audio to KWS.
                        runCatching { onWakeWord(keyword) }
                            .onFailure { error -> runCatching { onInferenceError(error) } }
                        runCatching { spotter.reset(stream) }
                        synchronized(frameLock) {
                            frameBuffer.discardPending()
                        }
                        break
                    }
                }
            } catch (error: Exception) {
                // A recoverable JNI/decode error must not permanently wedge the
                // drain worker or leave the stream carrying corrupt partial state.
                runCatching { spotter.reset(stream) }
                runCatching { onInferenceError(error) }
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(frameLock) {
                frameBuffer.discardPending()
                drainScheduled = false
            }
            // Queue native release after any in-flight decode to avoid freeing JNI
            // state while the worker is still inside sherpa-onnx.
            runCatching {
                executor.execute {
                    runCatching { stream.release() }
                    runCatching { spotter.release() }
                }
                executor.shutdown()
            }.onFailure {
                executor.shutdownNow()
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        // At 100 ms per capture frame, the queue bounds latency and memory to ~1 s.
        private const val MAX_QUEUED_FRAMES = 10
    }
}
