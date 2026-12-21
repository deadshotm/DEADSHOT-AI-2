package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorNarrationBeat
import com.deadshot.ai.core.media.CreatorNarrationRole
import com.deadshot.ai.core.media.CreatorTimelineAsset
import com.deadshot.ai.core.media.CreatorTimelineCanvas
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorTimelineTrustContext
import com.deadshot.ai.core.media.CreatorTimelineValidator
import com.deadshot.ai.core.media.CreatorVisualTreatment
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorTimelineContractTest {
    private val trust = CreatorTimelineTrustContext(
        commerciallyClearedAssetIds = setOf("asset-venus"),
        verifiedClaimIds = setOf("claim-venus-temperature")
    )

    private fun validProject(
        canvas: CreatorTimelineCanvas = CreatorTimelineCanvas(1920, 1080),
        visualClips: List<CreatorTimelineClip> = listOf(
            CreatorTimelineClip(
                id = "venus-visual",
                track = CreatorTimelineTrack.FOOTAGE,
                startFrame = 0,
                durationFrames = 100,
                beatIds = listOf("beat-1"),
                claimIds = listOf("claim-venus-temperature"),
                assetIds = listOf("asset-venus"),
                visualTreatment = CreatorVisualTreatment.MOVING_FOOTAGE,
                motionDescription = "Slow camera push toward the animated planetary atmosphere."
            )
        ),
        narrationClips: List<CreatorTimelineClip> = listOf(
            CreatorTimelineClip(
                id = "primary-voice",
                track = CreatorTimelineTrack.NARRATION,
                startFrame = 0,
                durationFrames = 100,
                beatIds = listOf("beat-1"),
                voiceProfileId = "channel-primary",
                narrationRole = CreatorNarrationRole.PRIMARY
            )
        )
    ) = CreatorTimelineProject(
        id = "venus-doc",
        title = "Venus — Earth's Evil Twin",
        canvas = canvas,
        durationFrames = 100,
        primaryNarratorId = "channel-primary",
        narrationBeats = listOf(
            CreatorNarrationBeat(
                id = "beat-1",
                startFrame = 0,
                durationFrames = 100,
                claimIds = listOf("claim-venus-temperature")
            )
        ),
        assets = listOf(
            CreatorTimelineAsset(
                id = "asset-venus",
                sha256 = "a".repeat(64),
                sourceReference = "owner-created:venus-visual-01"
            )
        ),
        clips = visualClips + narrationClips
    )

    @Test
    fun completeNarrationAndMotionTimelinePasses() {
        val report = CreatorTimelineValidator.validate(validProject(), trust)

        assertTrue(report.blockers.toString(), report.mayRenderPreview)
        assertTrue(report.warnings.toString(), report.mayRenderFinal)
    }

    @Test
    fun staticImageAloneCannotCoverNarrationBeat() {
        val project = validProject(
            visualClips = listOf(
                CreatorTimelineClip(
                    id = "still-venus",
                    track = CreatorTimelineTrack.FOOTAGE,
                    startFrame = 0,
                    durationFrames = 100,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-venus-temperature"),
                    assetIds = listOf("asset-venus"),
                    visualTreatment = CreatorVisualTreatment.STATIC_IMAGE
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertFalse(report.mayRenderPreview)
        assertTrue(report.blockers.any { it.code == "MEANINGFUL_VISUAL_COVERAGE_GAP" })
    }

    @Test
    fun sequentialMotionClipsCanCoverOneNarrationBeatWithoutGaps() {
        val project = validProject(
            visualClips = listOf(
                CreatorTimelineClip(
                    id = "venus-shot-a",
                    track = CreatorTimelineTrack.FOOTAGE,
                    startFrame = 0,
                    durationFrames = 40,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-venus-temperature"),
                    assetIds = listOf("asset-venus"),
                    visualTreatment = CreatorVisualTreatment.MOVING_FOOTAGE,
                    motionDescription = "Slow push-in."
                ),
                CreatorTimelineClip(
                    id = "venus-shot-b",
                    track = CreatorTimelineTrack.GRAPHICS,
                    startFrame = 40,
                    durationFrames = 60,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-venus-temperature"),
                    visualTreatment = CreatorVisualTreatment.ANIMATED_GRAPHIC,
                    motionDescription = "Temperature scale animates into view."
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.toString(), report.mayRenderPreview)
    }

    @Test
    fun visualCoverageGapBlocksPreview() {
        val project = validProject(
            visualClips = listOf(
                CreatorTimelineClip(
                    id = "shot-a",
                    track = CreatorTimelineTrack.FOOTAGE,
                    startFrame = 0,
                    durationFrames = 40,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-venus-temperature"),
                    assetIds = listOf("asset-venus"),
                    visualTreatment = CreatorVisualTreatment.MOVING_FOOTAGE,
                    motionDescription = "Camera moves forward."
                ),
                CreatorTimelineClip(
                    id = "shot-b",
                    track = CreatorTimelineTrack.GRAPHICS,
                    startFrame = 50,
                    durationFrames = 50,
                    beatIds = listOf("beat-1"),
                    claimIds = listOf("claim-venus-temperature"),
                    visualTreatment = CreatorVisualTreatment.ANIMATED_CHART,
                    motionDescription = "Data bars grow."
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.any { it.code == "MEANINGFUL_VISUAL_COVERAGE_GAP" })
    }

    @Test
    fun chartAndMapWithoutStructuredDataAreBlockedFromPreview() {
        listOf(
            CreatorVisualTreatment.ANIMATED_CHART,
            CreatorVisualTreatment.ANIMATED_MAP
        ).forEach { treatment ->
            val base = validProject()
            val project = base.copy(
                clips = base.clips.map { clip ->
                    if (clip.id == "venus-visual") {
                        clip.copy(visualTreatment = treatment, assetIds = emptyList())
                    } else clip
                }
            )
            val report = CreatorTimelineValidator.validate(project, trust)
            assertFalse(report.mayRenderPreview)
            assertTrue(report.blockers.any { it.code == "DATA_VISUAL_PAYLOAD_MISSING" })
        }
    }

    @Test
    fun sourceLinkedChartAndMapPayloadsPassValidation() {
        val treatments = listOf(
            CreatorVisualTreatment.ANIMATED_CHART to com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = "venus-visual",
                title = "Atmospheric pressure",
                subtitle = "Illustrative test dataset",
                sourceClaimId = "claim-venus-temperature",
                chartType = com.deadshot.ai.core.media.CreatorChartType.LINE,
                chartPoints = listOf(
                    com.deadshot.ai.core.media.CreatorChartPoint("Surface", 92.0),
                    com.deadshot.ai.core.media.CreatorChartPoint("Clouds", 45.0),
                    com.deadshot.ai.core.media.CreatorChartPoint("Upper", 1.0)
                )
            ),
            CreatorVisualTreatment.ANIMATED_MAP to com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = "venus-visual",
                title = "Probe path",
                subtitle = "Schematic coordinate plot",
                sourceClaimId = "claim-venus-temperature",
                mapPoints = listOf(
                    com.deadshot.ai.core.media.CreatorMapPoint("A", 10.0, 20.0),
                    com.deadshot.ai.core.media.CreatorMapPoint("B", 11.5, 22.0),
                    com.deadshot.ai.core.media.CreatorMapPoint("C", 13.0, 23.0)
                )
            )
        )
        treatments.forEach { (treatment, data) ->
            val base = validProject()
            val project = base.copy(
                clips = base.clips.map { clip ->
                    if (clip.id == "venus-visual") {
                        clip.copy(visualTreatment = treatment, assetIds = emptyList())
                    } else clip
                },
                dataVisuals = listOf(data)
            )
            val report = CreatorTimelineValidator.validate(project, trust)
            assertTrue(report.blockers.toString(), report.mayRenderPreview)
            assertTrue(report.warnings.toString(), report.mayRenderFinal)
        }
    }

    @Test
    fun invalidChartAndMapMeasurementsAreRejected() {
        val base = validProject()
        val chartClip = base.clips.first { it.id == "venus-visual" }
            .copy(visualTreatment = CreatorVisualTreatment.ANIMATED_CHART, assetIds = emptyList())
        val invalidChart = base.copy(
            clips = base.clips.map { if (it.id == chartClip.id) chartClip else it },
            dataVisuals = listOf(com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = chartClip.id,
                title = "Invalid chart",
                subtitle = "",
                sourceClaimId = "claim-venus-temperature",
                chartType = com.deadshot.ai.core.media.CreatorChartType.BAR,
                chartPoints = listOf(
                    com.deadshot.ai.core.media.CreatorChartPoint("A", Double.NaN),
                    com.deadshot.ai.core.media.CreatorChartPoint("B", 1.0)
                )
            ))
        )
        assertTrue(
            CreatorTimelineValidator.validate(invalidChart, trust).blockers.any {
                it.code == "CHART_POINTS_INVALID"
            }
        )

        val mapClip = chartClip.copy(visualTreatment = CreatorVisualTreatment.ANIMATED_MAP)
        val invalidMap = base.copy(
            clips = base.clips.map { if (it.id == mapClip.id) mapClip else it },
            dataVisuals = listOf(com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = mapClip.id,
                title = "Invalid map",
                subtitle = "",
                sourceClaimId = "claim-venus-temperature",
                mapPoints = listOf(
                    com.deadshot.ai.core.media.CreatorMapPoint("A", 95.0, 20.0),
                    com.deadshot.ai.core.media.CreatorMapPoint("B", 10.0, 25.0)
                )
            ))
        )
        assertTrue(
            CreatorTimelineValidator.validate(invalidMap, trust).blockers.any {
                it.code == "MAP_POINTS_INVALID"
            }
        )
    }

    @Test
    fun unapprovedAssetRightsAllowReviewPreviewButBlockFinalExport() {
        val project = validProject()
        val report = CreatorTimelineValidator.validate(
            project,
            trust.copy(commerciallyClearedAssetIds = emptySet())
        )

        assertTrue(report.mayRenderPreview)
        assertTrue(report.warnings.any { it.code == "CLIP_ASSET_RIGHTS_NOT_CLEARED" })
        assertFalse(report.mayRenderFinal)
    }

    @Test
    fun unverifiedFactsAllowReviewPreviewButBlockFinalExport() {
        val project = validProject()
        val report = CreatorTimelineValidator.validate(
            project,
            trust.copy(verifiedClaimIds = emptySet())
        )

        assertTrue(report.mayRenderPreview)
        assertTrue(report.warnings.any { it.code == "NARRATION_CLAIM_UNVERIFIED" })
        assertTrue(report.warnings.any { it.code == "CLIP_CLAIM_UNVERIFIED" })
        assertFalse(report.mayRenderFinal)
    }

    @Test
    fun primaryNarratorCannotSilentlyChangeBetweenProjectsClips() {
        val project = validProject(
            narrationClips = listOf(
                CreatorTimelineClip(
                    id = "wrong-voice",
                    track = CreatorTimelineTrack.NARRATION,
                    startFrame = 0,
                    durationFrames = 100,
                    beatIds = listOf("beat-1"),
                    voiceProfileId = "another-voice",
                    narrationRole = CreatorNarrationRole.PRIMARY
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.any { it.code == "PRIMARY_VOICE_CHANGED" })
    }

    @Test
    fun secondaryExpertVoiceRequiresAttribution() {
        val project = validProject(
            narrationClips = listOf(
                CreatorTimelineClip(
                    id = "expert-quote",
                    track = CreatorTimelineTrack.NARRATION,
                    startFrame = 0,
                    durationFrames = 100,
                    beatIds = listOf("beat-1"),
                    voiceProfileId = "expert-voice",
                    narrationRole = CreatorNarrationRole.ATTRIBUTED_EXPERT_QUOTE
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.any { it.code == "SECONDARY_VOICE_UNATTRIBUTED" })
    }

    @Test
    fun exportCanvasCannotExceedTwoKCeiling() {
        val report = CreatorTimelineValidator.validate(
            validProject(canvas = CreatorTimelineCanvas(3840, 2160)),
            trust
        )

        assertTrue(report.blockers.any { it.code == "CANVAS_OUTSIDE_2K_LIMIT" })
    }

    @Test
    fun narrationMustCoverTheEntireBeat() {
        val project = validProject(
            narrationClips = listOf(
                CreatorTimelineClip(
                    id = "short-narration",
                    track = CreatorTimelineTrack.NARRATION,
                    startFrame = 0,
                    durationFrames = 80,
                    beatIds = listOf("beat-1"),
                    voiceProfileId = "channel-primary",
                    narrationRole = CreatorNarrationRole.PRIMARY
                )
            )
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.any { it.code == "NARRATION_COVERAGE_GAP" })
    }
    @Test
    fun visibleCopyAtConfiguredLimitsIsAccepted() {
        val base = validProject()
        val project = base.copy(
            clips = base.clips.map { clip ->
                if (clip.id == "venus-visual") {
                    clip.copy(
                        headlineText = "H".repeat(160),
                        supportingText = "S".repeat(600)
                    )
                } else clip
            }
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertTrue(report.blockers.toString(), report.mayRenderPreview)
    }

    @Test
    fun overlongVisibleCopyBlocksPreview() {
        val base = validProject()
        val project = base.copy(
            clips = base.clips.map { clip ->
                if (clip.id == "venus-visual") {
                    clip.copy(
                        headlineText = "H".repeat(161),
                        supportingText = "S".repeat(601)
                    )
                } else clip
            }
        )

        val report = CreatorTimelineValidator.validate(project, trust)

        assertFalse(report.mayRenderPreview)
        assertTrue(report.blockers.any { it.code == "CLIP_HEADLINE_TOO_LONG" })
        assertTrue(report.blockers.any { it.code == "CLIP_SUPPORTING_TEXT_TOO_LONG" })
    }

    @Test
    fun missingResearchClaimLinksAllowPreviewButHoldFinalExport() {
        val base = validProject()
        val unlinked = base.copy(
            narrationBeats = base.narrationBeats.map { it.copy(claimIds = emptyList()) },
            clips = base.clips.map { clip ->
                if (clip.track.isVisual) clip.copy(claimIds = emptyList()) else clip
            }
        )
        val report = CreatorTimelineValidator.validate(
            unlinked,
            trust.copy(verifiedClaimIds = emptySet())
        )

        assertTrue(report.blockers.toString(), report.mayRenderPreview)
        assertFalse(report.warnings.toString(), report.mayRenderFinal)
        assertTrue(report.warnings.any { it.code == "NARRATION_BEAT_EVIDENCE_NOT_LINKED" })
    }


    @Test
    fun structuredChartAndMapPayloadsRoundTripThroughTimelineCodec() {
        val base = validProject()
        val chartClip = base.clips.first { it.id == "venus-visual" }
            .copy(visualTreatment = CreatorVisualTreatment.ANIMATED_CHART, assetIds = emptyList())
        val chart = base.copy(
            clips = base.clips.map { if (it.id == chartClip.id) chartClip else it },
            dataVisuals = listOf(com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = chartClip.id,
                title = "Surface temperature",
                subtitle = "Owner-reviewed source values",
                sourceClaimId = "claim-venus-temperature",
                chartType = com.deadshot.ai.core.media.CreatorChartType.BAR,
                chartPoints = listOf(
                    com.deadshot.ai.core.media.CreatorChartPoint("Surface", 735.0),
                    com.deadshot.ai.core.media.CreatorChartPoint("Cloud layer", 390.0)
                )
            ))
        )
        val encodedChart = com.deadshot.ai.core.media.CreatorTimelineProjectCodec.encode(chart)
        val decodedChart = com.deadshot.ai.core.media.CreatorTimelineProjectCodec.decode(encodedChart)
        assertTrue(chart == decodedChart)

        val mapClip = chartClip.copy(visualTreatment = CreatorVisualTreatment.ANIMATED_MAP)
        val map = base.copy(
            clips = base.clips.map { if (it.id == mapClip.id) mapClip else it },
            dataVisuals = listOf(com.deadshot.ai.core.media.CreatorTimelineDataVisual(
                clipId = mapClip.id,
                title = "Mission track",
                subtitle = "Coordinate path supplied by reviewed source data",
                sourceClaimId = "claim-venus-temperature",
                mapPoints = listOf(
                    com.deadshot.ai.core.media.CreatorMapPoint("Entry", 12.1, 45.2),
                    com.deadshot.ai.core.media.CreatorMapPoint("Peak", 14.3, 46.8)
                )
            ))
        )
        val encodedMap = com.deadshot.ai.core.media.CreatorTimelineProjectCodec.encode(map)
        val decodedMap = com.deadshot.ai.core.media.CreatorTimelineProjectCodec.decode(encodedMap)
        assertTrue(map == decodedMap)
    }

    @Test
    fun audioMixSettingsRoundTripThroughTimelineCodec() {
        val base = validProject()
        val music = CreatorTimelineClip(
            id = "music-bed",
            track = CreatorTimelineTrack.MUSIC,
            startFrame = 0,
            durationFrames = 100,
            assetIds = listOf("asset-venus"),
            audioGain = 1.5f,
            audioFadeInFrames = 12,
            audioFadeOutFrames = 18
        )
        val project = base.copy(clips = base.clips + music)
        val decoded = com.deadshot.ai.core.media.CreatorTimelineProjectCodec.decode(
            com.deadshot.ai.core.media.CreatorTimelineProjectCodec.encode(project)
        )
        assertTrue(project == decoded)
    }

    @Test
    fun invalidAudioGainAndOverlappingFadesBlockPreview() {
        val base = validProject()
        val badGain = base.copy(clips = base.clips + CreatorTimelineClip(
            id = "bad-gain",
            track = CreatorTimelineTrack.MUSIC,
            startFrame = 0,
            durationFrames = 100,
            assetIds = listOf("asset-venus"),
            audioGain = Float.NaN
        ))
        val gainReport = CreatorTimelineValidator.validate(badGain, trust)
        assertFalse(gainReport.mayRenderPreview)
        assertTrue(gainReport.blockers.any { it.code == "AUDIO_GAIN_INVALID" })

        val badFade = base.copy(clips = base.clips + CreatorTimelineClip(
            id = "bad-fade",
            track = CreatorTimelineTrack.AMBIENCE,
            startFrame = 0,
            durationFrames = 100,
            assetIds = listOf("asset-venus"),
            audioFadeInFrames = 70,
            audioFadeOutFrames = 40
        ))
        val fadeReport = CreatorTimelineValidator.validate(badFade, trust)
        assertFalse(fadeReport.mayRenderPreview)
        assertTrue(fadeReport.blockers.any { it.code == "AUDIO_FADE_RANGE_INVALID" })
    }

}
