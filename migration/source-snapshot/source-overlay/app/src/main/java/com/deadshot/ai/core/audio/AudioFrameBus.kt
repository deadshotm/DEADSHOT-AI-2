package com.deadshot.ai.core.audio

import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.sqrt

/** A processor consumes transient mono float PCM frames; implementations must not retain raw audio. */
fun interface AudioFrameProcessor {
    fun onAudioFrame(samples: FloatArray, sampleRate: Int)
}

/** Shared in-process fan-out so only one AudioRecord owns the microphone. */
object AudioFrameBus {
    private val processors = CopyOnWriteArraySet<AudioFrameProcessor>()

    fun register(processor: AudioFrameProcessor) { processors.add(processor) }
    fun unregister(processor: AudioFrameProcessor) { processors.remove(processor) }

    internal fun publish(samples: FloatArray, sampleRate: Int) {
        processors.forEach { processor ->
            runCatching { processor.onAudioFrame(samples, sampleRate) }
        }
    }

    fun processorCount(): Int = processors.size
}

/** Lightweight energy/VAD pre-gate. This is not a speech recognizer or sound classifier. */
class EnergyVoiceActivityGate(
    private val thresholdRms: Float = 0.012f,
    private val onVoiceActivity: (Boolean) -> Unit
) : AudioFrameProcessor {
    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty()) return
        var energy = 0.0
        samples.forEach { energy += it.toDouble() * it.toDouble() }
        val rms = sqrt(energy / samples.size).toFloat()
        onVoiceActivity(rms >= thresholdRms)
    }
}
