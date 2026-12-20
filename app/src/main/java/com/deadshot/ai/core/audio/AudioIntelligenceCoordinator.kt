package com.deadshot.ai.core.audio

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-stream router for the resident wake-word model and opt-in environment tagging.
 * The owner constructs processors only after their model packs have been verified.
 */
class AudioIntelligenceCoordinator(
    private val wakeWordProcessor: AudioFrameProcessor,
    private val commandVadProcessor: AudioFrameProcessor,
    private val environmentProcessor: AudioFrameProcessor?,
    private val onWakeWord: (String) -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    @Volatile private var awaitingCommand = false
    @Volatile private var environmentMonitoring = false

    fun onWakeWordDetected(phrase: String) {
        if (closed.get() || awaitingCommand) return
        awaitingCommand = true
        onWakeWord(phrase)
    }

    /** Call after the command utterance has been transcribed and handled. */
    fun finishCommand() {
        awaitingCommand = false
    }

    /** Environmental monitoring is explicit opt-in; it is off by default. */
    fun setEnvironmentMonitoring(enabled: Boolean) {
        environmentMonitoring = enabled && environmentProcessor != null && !closed.get()
    }

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get()) return
        // Avoid running KWS over the owner's command (and over DEADSHOT's own voice).
        // This also prevents repeated wake triggers and saves CPU during transcription.
        if (!awaitingCommand) {
            wakeWordProcessor.onAudioFrame(samples, sampleRate)
        } else {
            commandVadProcessor.onAudioFrame(samples, sampleRate)
        }
        if (environmentMonitoring) environmentProcessor?.onAudioFrame(samples, sampleRate)
    }

    fun attach() {
        check(!closed.get()) { "Audio coordinator is closed." }
        AudioFrameBus.register(this)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            AudioFrameBus.unregister(this)
            awaitingCommand = false
            environmentMonitoring = false
            (wakeWordProcessor as? Closeable)?.close()
            (commandVadProcessor as? Closeable)?.close()
            (environmentProcessor as? Closeable)?.close()
        }
    }
}
