package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorNarrationBeat
import com.deadshot.ai.core.media.CreatorNarrationRole
import com.deadshot.ai.core.media.CreatorTimelineCanvas
import com.deadshot.ai.core.media.CreatorTimelineClaimMapper
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorVisualTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorTimelineClaimMapperTest {
    private fun project() = CreatorTimelineProject(
        id = "claim-map-project",
        title = "Evidence mapping test",
        canvas = CreatorTimelineCanvas(1920, 1080),
        durationFrames = 120,
        primaryNarratorId = "channel-primary",
        narrationBeats = listOf(
            CreatorNarrationBeat("beat-1", 0, 60),
            CreatorNarrationBeat("beat-2", 60, 60)
        ),
        assets = emptyList(),
        clips = listOf(
            CreatorTimelineClip(
                id = "visual-1",
                track = CreatorTimelineTrack.GRAPHICS,
                startFrame = 0,
                durationFrames = 60,
                beatIds = listOf("beat-1"),
                visualTreatment = CreatorVisualTreatment.ANIMATED_GRAPHIC,
                motionDescription = "A slow orbiting animated scientific diagram."
            ),
            CreatorTimelineClip(
                id = "narration-1",
                track = CreatorTimelineTrack.NARRATION,
                startFrame = 0,
                durationFrames = 120,
                beatIds = listOf("beat-1", "beat-2"),
                voiceProfileId = "channel-primary",
                narrationRole = CreatorNarrationRole.PRIMARY
            )
        )
    )

    @Test
    fun verifiedClaimIsMappedToBeatAndItsVisualClipOnly() {
        val mapped = CreatorTimelineClaimMapper.mapVerifiedClaims(
            project = project(),
            beatId = "beat-1",
            claimIds = listOf("claim-venus-1"),
            verifiedClaimIds = setOf("claim-venus-1")
        )

        assertEquals(listOf("claim-venus-1"), mapped.narrationBeats.first { it.id == "beat-1" }.claimIds)
        assertEquals(listOf("claim-venus-1"), mapped.clips.first { it.id == "visual-1" }.claimIds)
        assertTrue(mapped.narrationBeats.first { it.id == "beat-2" }.claimIds.isEmpty())
        assertTrue(mapped.clips.first { it.id == "narration-1" }.claimIds.isEmpty())
    }

    @Test
    fun unverifiedClaimAndUnknownBeatAreRejected() {
        assertTrue(runCatching {
            CreatorTimelineClaimMapper.mapVerifiedClaims(
                project(), "beat-1", listOf("claim-pending"), emptySet()
            )
        }.isFailure)
        assertTrue(runCatching {
            CreatorTimelineClaimMapper.mapVerifiedClaims(
                project(), "beat-missing", listOf("claim-venus-1"), setOf("claim-venus-1")
            )
        }.isFailure)
    }
}
