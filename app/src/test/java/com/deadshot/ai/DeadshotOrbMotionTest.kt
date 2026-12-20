package com.deadshot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadshotOrbMotionTest {
    @Test
    fun allRuntimeStatesHaveDistinctOrbMotionProfiles() {
        val idle = orbMotionProfile("IDLE")
        val listening = orbMotionProfile("LISTENING")
        val thinking = orbMotionProfile("THINKING")
        val processing = orbMotionProfile("PROCESSING")
        val speaking = orbMotionProfile("SPEAKING")
        val error = orbMotionProfile("ERROR")

        assertEquals(22_000, idle.rotationMillis)
        assertEquals(8_200, listening.rotationMillis)
        assertEquals(3_800, thinking.rotationMillis)
        assertEquals(thinking, processing)
        assertEquals(6_800, speaking.rotationMillis)
        assertEquals(24_000, error.rotationMillis)
        assertTrue(thinking.glowAlpha > listening.glowAlpha)
        assertTrue(speaking.pulseMillis < idle.pulseMillis)
        assertTrue(error.error)
    }

    @Test
    fun stateMatchingIsCaseInsensitiveAndSupportsAliases() {
        assertEquals(orbMotionProfile("LISTENING"), orbMotionProfile("listening"))
        assertEquals(orbMotionProfile("THINKING"), orbMotionProfile("Generating"))
        assertEquals(orbMotionProfile("PROCESSING"), orbMotionProfile("executing"))
        assertEquals(orbMotionProfile("SPEAKING"), orbMotionProfile("speaking"))
        assertEquals(orbMotionProfile("ERROR"), orbMotionProfile("runtime error"))
    }
}
