package com.deadshot.ai.core.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Converts post-wake speech segments to offline Whisper text using the same shared mic stream.
 * The caller should pass coordinator.finishCommand() as onCommandComplete.
 */
class WakeWordCommandTranscriber(
    modelPath: String,
    private val asr: OfflineAsrRuntime,
    private val scope: CoroutineScope,
    private val onTranscript: (OfflineTranscription) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val onCommandComplete: () -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val processing = AtomicBoolean(false)
    private val vad = SherpaSileroVadProcessor(modelPath) { samples, _ ->
        if (!closed.get() && processing.compareAndSet(false, true)) {
            scope.launch {
                try {
                    val result = asr.transcribeSamples(samples)
                    if (!closed.get()) onTranscript(result)
                } catch (error: Throwable) {
                    if (!closed.get()) onError(error)
                } finally {
                    processing.set(false)
                    if (!closed.get()) onCommandComplete()
                }
            }
        }
    }

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (!closed.get()) vad.onAudioFrame(samples, sampleRate)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) vad.close()
    }
}
