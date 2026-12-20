package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sherpa-ONNX streaming keyword spotter adapter.
 * Inference runs on a dedicated single worker so native decoding never blocks
 * the microphone capture thread. At most one frame is queued/in flight.
 */
class SherpaWakeWordProcessor(
    modelConfig: OnlineModelConfig,
    keywordsFile: String,
    private val threshold: Float = 0.25f,
    private val onWakeWord: (String) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val framePending = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Deadshot-WakeWord").apply { priority = Thread.NORM_PRIORITY }
    }
    private val spotter = KeywordSpotter(
        config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = 16_000, featureDim = 80),
            modelConfig = modelConfig,
            keywordsFile = keywordsFile,
            keywordsThreshold = threshold,
        )
    )
    // The validated model keyword file supplies BPE tokens. Sherpa's inline
    // createStream(keywords) overload also expects tokenized text, not raw "deadshot".
    private val stream: OnlineStream = spotter.createStream()

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != 16_000 || samples.isEmpty()) return
        if (!framePending.compareAndSet(false, true)) return
        val frame = samples.copyOf()
        try {
            executor.execute {
                try {
                    if (closed.get()) return@execute
                    stream.acceptWaveform(frame, sampleRate)
                    while (!closed.get() && spotter.isReady(stream)) {
                        spotter.decode(stream)
                        val result = spotter.getResult(stream)
                        // This spotter is configured with exactly one verified BPE keyword.
                        // Sherpa's BPE result text need not equal the original un-tokenized phrase.
                        if (result.keyword.isNotBlank()) {
                            onWakeWord(result.keyword)
                            spotter.reset(stream)
                            break
                        }
                    }
                } finally {
                    framePending.set(false)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            framePending.set(false)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            // Queue native release after any in-flight decode to avoid freeing JNI state mid-call.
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
}
