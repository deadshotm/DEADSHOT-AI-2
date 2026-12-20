package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sherpa-ONNX streaming keyword spotter adapter.
 *
 * Native decoding runs on a dedicated serial worker. AudioRecord only copies a
 * frame into a small bounded queue, so a slower handset cannot block microphone
 * capture. If the worker falls behind, the queue reports a discontinuity and the
 * decoder is reset before consuming the next frame. A native runtime fault is
 * surfaced and stops this adapter instead of silently listening forever.
 */
class SherpaWakeWordProcessor(
    modelConfig: OnlineModelConfig,
    keywordsFile: String,
    private val threshold: Float = 0.25f,
    private val onWakeWord: (String) -> Unit,
    private val onProcessingError: (Throwable) -> Unit = {},
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val spotter = KeywordSpotter(
        config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
            keywordsFile = keywordsFile,
            keywordsThreshold = threshold,
        )
    )

    // The validated model keyword file supplies BPE tokens. Sherpa's inline
    // createStream(keywords) overload also expects tokenized text, not raw "deadshot".
    private val stream: OnlineStream = spotter.createStream()

    private val dispatcher = BoundedAudioFrameDispatcher(
        maxQueuedFrames = MAX_QUEUED_FRAMES,
        processFrame = ::processFrame,
        onProcessingError = ::reportProcessingError,
        onClose = {
            runCatching { stream.release() }
            runCatching { spotter.release() }
        }
    )

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || failed.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return
        dispatcher.submit(samples)
    }

    private fun processFrame(samples: FloatArray, discontinuity: Boolean) {
        if (closed.get() || failed.get()) return
        if (discontinuity) spotter.reset(stream)

        stream.acceptWaveform(samples, SAMPLE_RATE)
        while (!closed.get() && !failed.get() && spotter.isReady(stream)) {
            spotter.decode(stream)
            val result = spotter.getResult(stream)
            // This spotter is configured with exactly one verified BPE keyword.
            // Sherpa's BPE result text need not equal the original un-tokenized phrase.
            if (result.keyword.isNotBlank()) {
                // Reset before invoking app code so a callback failure cannot leave
                // the native stream latched on the previous detection.
                spotter.reset(stream)
                try {
                    onWakeWord(result.keyword)
                } catch (error: Throwable) {
                    reportProcessingError(error)
                    return
                }
                break
            }
        }
    }

    private fun reportProcessingError(error: Throwable) {
        if (closed.get() || !failed.compareAndSet(false, true)) return
        dispatcher.clearPendingFrames()
        runCatching { onProcessingError(error) }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            // Native release is serialized after any in-flight decoder operation.
            dispatcher.close()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MAX_QUEUED_FRAMES = 6 // 600 ms at the shared 100 ms capture cadence.
    }
}
