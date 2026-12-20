package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorFrameMath
import com.deadshot.ai.core.media.CreatorNarrationBeat
import com.deadshot.ai.core.media.CreatorNarrationRole
import com.deadshot.ai.core.media.CreatorTimelineCanvas
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorVisualTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorFrameMathTest {
    private fun sampleProject(): CreatorTimelineProject {
        val visual = CreatorTimelineClip(
            id = "graphic",
            track = CreatorTimelineTrack.GRAPHICS,
            startFrame = 10,
            durationFrames = 50,
            beatIds = emptyList(),
            visualTreatment = CreatorVisualTreatment.ANIMATED_GRAPHIC,
            motionDescription = "A slow, deliberate orbital reveal."
        )
        val narration = CreatorTimelineClip(
            id = "narration",
            track = CreatorTimelineTrack.NARRATION,
            startFrame = 0,
            durationFrames = 100,
            voiceProfileId = "primary",
            narrationRole = CreatorNarrationRole.PRIMARY
        )
        return CreatorTimelineProject(
            id = "frame-math-test",
            title = "Frame Math",
            canvas = CreatorTimelineCanvas(1920, 1080),
            durationFrames = 100,
            primaryNarratorId = "primary",
            narrationBeats = emptyList<CreatorNarrationBeat>(),
            assets = emptyList(),
            clips = listOf(narration, visual)
        )
    }

    @Test
    fun progressUsesHalfOpenClipBoundaries() {
        assertEquals(0f, CreatorFrameMath.progressAt(10, 10, 50), 0.0001f)
        assertEquals(0.5f, CreatorFrameMath.progressAt(35, 10, 50), 0.0001f)
        assertEquals(1f, CreatorFrameMath.progressAt(60, 10, 50), 0.0001f)
        assertEquals(0f, CreatorFrameMath.progressAt(9, 10, 50), 0.0001f)
    }

    @Test
    fun progressRejectsInvalidDurationsAndIsBounded() {
        assertEquals(0f, CreatorFrameMath.progressAt(20, 10, 0), 0.0001f)
        assertEquals(0f, CreatorFrameMath.progressAt(20, -1, 50), 0.0001f)
        assertEquals(1f, CreatorFrameMath.progressAt(Long.MAX_VALUE, 10, 50), 0.0001f)
    }

    @Test
    fun easingFunctionsRemainWithinUnitInterval() {
        for (step in 0..100) {
            val input = step / 100f
            val out = CreatorFrameMath.easeOutCubic(input)
            val inOut = CreatorFrameMath.easeInOutCubic(input)
            assertTrue(out in 0f..1f)
            assertTrue(inOut in 0f..1f)
        }
        assertEquals(0.875f, CreatorFrameMath.easeOutCubic(0.5f), 0.0001f)
        assertEquals(0.5f, CreatorFrameMath.easeInOutCubic(0.5f), 0.0001f)
    }

    @Test
    fun frameToMillisUsesRationalFrameRate() {
        assertEquals(1_000L, CreatorFrameMath.frameToMillis(30, 30, 1))
        assertEquals(1_001L, CreatorFrameMath.frameToMillis(30, 30_000, 1_001))
    }

    @Test
    fun activeVisualsExcludeAudioAndRespectTimelineOrder() {
        val project = sampleProject()
        val active = CreatorFrameMath.activeVisuals(project, 20)
        assertEquals(1, active.size)
        assertEquals("graphic", active.single().clip.id)
        assertEquals(0.2f, active.single().progress, 0.0001f)
    }

    @Test
    fun visualClipIsInactiveAtExclusiveEnd() {
        val active = CreatorFrameMath.activeVisuals(sampleProject(), 60)
        assertFalse(active.any { it.clip.id == "graphic" })
    }
}
