package com.deadshot.ai.core.audio

import com.k2fsa.sherpa.onnx.AudioTagging
import com.k2fsa.sherpa.onnx.AudioTaggingConfig
import com.k2fsa.sherpa.onnx.AudioTaggingModelConfig
import com.k2fsa.sherpa.onnx.OfflineZipformerAudioTaggingModelConfig
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class DetectedSoundEvent(val label: String, val confidence: Float, val timestampMs: Long)

/**
 * Sherpa-ONNX AudioSet tagging over short rolling windows.
 * Model/labels must be downloaded and SHA-256 verified before initialization.
 * Inference runs off the microphone thread; raw PCM is held only in a bounded window.
 */
class SherpaEnvironmentalSoundProcessor(
    modelPath: String,
    labelsPath: String,
    private val windowSeconds: Float = 1.5f,
    private val threshold: Float = 0.35f,
    private val cooldownMs: Long = 4_000L,
    private val onEvents: (List<DetectedSoundEvent>) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val classificationPending = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Deadshot-AudioTagging").apply { priority = Thread.NORM_PRIORITY }
    }
    private val tagger = AudioTagging(
        config = AudioTaggingConfig(
            model = AudioTaggingModelConfig(
                zipformer = OfflineZipformerAudioTaggingModelConfig(model = modelPath),
                numThreads = 1,
                debug = false,
                provider = "cpu",
            ),
            labels = labelsPath,
            topK = 8,
        )
    )
    private val lock = Any()
    private val window = ArrayList<Float>(24_000)
    private val requiredSamples = (16_000 * windowSeconds).toInt().coerceAtLeast(8_000)
    private val lastReported = HashMap<String, Long>()

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != 16_000 || samples.isEmpty()) return
        val ready: FloatArray? = synchronized(lock) {
            window.addAll(samples.toList())
            if (window.size < requiredSamples) null
            else {
                val result = FloatArray(requiredSamples) { window[it] }
                val keep = 4_000 // 250 ms overlap for event continuity
                val tail = window.takeLast(keep)
                window.clear()
                window.addAll(tail)
                result
            }
        }
        if (ready != null && classificationPending.compareAndSet(false, true)) {
            try {
                executor.execute {
                    try {
                        if (!closed.get()) classify(ready)
                    } finally {
                        classificationPending.set(false)
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                classificationPending.set(false)
            }
        }
    }

    private fun classify(samples: FloatArray) {
        if (closed.get()) return
        val stream = tagger.createStream()
        try {
            stream.acceptWaveform(samples, 16_000)
            val now = System.currentTimeMillis()
            val events = tagger.compute(stream, 8)
                .filter { it.prob >= threshold }
                .filter { event ->
                    val previous = lastReported[event.name] ?: 0L
                    if (now - previous < cooldownMs) false
                    else { lastReported[event.name] = now; true }
                }
                .map { DetectedSoundEvent(it.name, it.prob, now) }
            if (events.isNotEmpty() && !closed.get()) onEvents(events)
        } finally {
            stream.release()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(lock) { window.clear() }
            // Release the native tagger after any in-flight classification has completed.
            // Do not free JNI state concurrently with tagger.compute().
            runCatching {
                executor.execute {
                    try {
                        tagger.release()
                    } finally {
                        lastReported.clear()
                    }
                }
                executor.shutdown()
            }.onFailure {
                executor.shutdownNow()
            }
        }
    }
}
