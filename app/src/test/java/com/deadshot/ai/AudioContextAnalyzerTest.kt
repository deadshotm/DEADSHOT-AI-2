package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioContextAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioContextAnalyzerTest {
    @Test
    fun reportsQuietSignalWithoutKeepingAudio() {
        val result = AudioContextAnalyzer.analyze(FloatArray(1600))
        assertEquals(100L, result.durationMs)
        assertEquals("quiet", result.acousticState)
        assertEquals(0f, result.rms)
    }

    @Test
    fun detectsPotentialClipping() {
        val result = AudioContextAnalyzer.analyze(FloatArray(1600) { 1f })
        assertEquals("possibly_clipped", result.acousticState)
        assertTrue(result.clippedSampleRatio > 0.99f)
    }
}
