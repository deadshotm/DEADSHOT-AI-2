package com.deadshot.ai.core.audio

import kotlin.math.abs
import kotlin.math.sqrt

data class AudioContextSnapshot(
    val durationMs: Long,
    val rms: Float,
    val peak: Float,
    val zeroCrossingRate: Float,
    val clippedSampleRatio: Float,
    val acousticState: String,
)

/**
 * Lightweight signal context only. It does not infer identity, emotion, intent or safety.
 * Keep snapshots, not the raw audio, when the owner enables event history.
 */
object AudioContextAnalyzer {
    fun analyze(samples: FloatArray, sampleRate: Int = 16_000): AudioContextSnapshot {
        require(sampleRate > 0)
        if (samples.isEmpty()) return AudioContextSnapshot(0, 0f, 0f, 0f, 0f, "no_audio")
        var energy = 0.0
        var peak = 0f
        var crossings = 0
        var clipped = 0
        for (i in samples.indices) {
            val value = samples[i]
            energy += value.toDouble() * value.toDouble()
            peak = maxOf(peak, abs(value))
            if (abs(value) >= 0.999f) clipped++
            if (i > 0 && ((samples[i - 1] >= 0f && value < 0f) ||
                        (samples[i - 1] < 0f && value >= 0f))) crossings++
        }
        val rms = sqrt(energy / samples.size).toFloat()
        val zcr = if (samples.size > 1) crossings.toFloat() / (samples.size - 1) else 0f
        val state = when {
            rms < 0.008f -> "quiet"
            peak > 0.98f || clipped.toFloat() / samples.size > 0.01f -> "possibly_clipped"
            zcr > 0.25f -> "high_frequency_or_noisy"
            else -> "audible_activity"
        }
        return AudioContextSnapshot(
            durationMs = samples.size * 1_000L / sampleRate,
            rms = rms,
            peak = peak,
            zeroCrossingRate = zcr,
            clippedSampleRatio = clipped.toFloat() / samples.size,
            acousticState = state,
        )
    }
}
