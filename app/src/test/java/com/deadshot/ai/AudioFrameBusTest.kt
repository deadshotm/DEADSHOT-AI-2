package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioFrameBus
import com.deadshot.ai.core.audio.AudioFrameProcessor
import com.deadshot.ai.core.audio.EnergyVoiceActivityGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFrameBusTest {
    @Test
    fun publishesFramesOnlyToRegisteredProcessors() {
        var received = 0
        val processor = AudioFrameProcessor { samples, rate ->
            assertEquals(16_000, rate)
            assertEquals(3, samples.size)
            received++
        }
        AudioFrameBus.register(processor)
        try {
            AudioFrameBus.publish(floatArrayOf(0.1f, 0.2f, 0.3f), 16_000)
            assertEquals(1, received)
        } finally {
            AudioFrameBus.unregister(processor)
        }
        AudioFrameBus.publish(floatArrayOf(0.1f), 16_000)
        assertEquals(1, received)
    }

    @Test
    fun energyGateSeparatesQuietAndLoudFrames() {
        val states = mutableListOf<Boolean>()
        val gate = EnergyVoiceActivityGate(thresholdRms = 0.01f) { states.add(it) }
        gate.onAudioFrame(FloatArray(160) { 0.001f }, 16_000)
        gate.onAudioFrame(FloatArray(160) { 0.1f }, 16_000)
        assertEquals(2, states.size)
        assertFalse(states[0])
        assertTrue(states[1])
    }
}
