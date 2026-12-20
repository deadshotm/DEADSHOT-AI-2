package com.deadshot.ai.core.skills

import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.media.CreatorMp4PreviewPipeline
import com.deadshot.ai.core.media.CreatorPreviewArtifactStore
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineTrustContext
import com.deadshot.ai.core.media.CreatorTimelineValidator
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import com.deadshot.ai.core.media.CreatorAndroidAssetFrameProvider
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Real local video-editor adapter. It renders a 960p H.264/AAC review MP4
 * from the saved procedural timeline and verified narration. It never clears
 * claims/rights or performs final export/publication.
 */
class CreatorVideoEditorSkill(
    private val profile: ProfessionalSkillProfile,
    private val projectsRootDirectory: File,
    private val timelineStore: CreatorTimelineProjectStore,
    private val previewArtifactStore: CreatorPreviewArtifactStore,
    private val previewPipeline: CreatorMp4PreviewPipeline = CreatorMp4PreviewPipeline()
) : DeadshotSkill {
    override val id: String = profile.id
    override val displayName: String = profile.displayName

    override suspend fun execute(task: BrainTask): Result<String> = try {
        require(task.skillId == id) { "Task skill ID does not match the video-editor specialist." }
        val projectId = WORKFLOW_ID.find(task.instruction)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Creator workflow ID is missing from the video-editor task.")
        val project = timelineStore.load(projectId)
            ?: throw IllegalStateException("The editable Creator timeline has not been saved.")
        val narration = CreatorNarrationManifestLoader.loadLatest(projectsRootDirectory, projectId)
            ?: throw IllegalStateException("A hash-verified offline narration manifest is required before editing.")
        require(narration.narratorProfileId == project.primaryNarratorId) {
            "Narration voice identity differs from the saved timeline's primary narrator."
        }
        val trust = CreatorTimelineTrustContext()
        val validation = CreatorTimelineValidator.validate(project, trust)
        require(validation.mayRenderPreview) {
            "Video preview is blocked: " + validation.blockers.joinToString { "${it.code}: ${it.message}" }
        }
        val previewsDirectory = File(projectsRootDirectory, "preview-approvals/$projectId/previews")
        if (!previewsDirectory.exists() && !previewsDirectory.mkdirs()) {
            throw IllegalStateException("Could not create the app-private review preview directory.")
        }
        val destination = File(previewsDirectory, "review-preview.mp4")
        val assetLibrary = CreatorTrustedAssetLibrary(File(projectsRootDirectory, "$projectId/assets"))
        val assetFrameProvider = CreatorAndroidAssetFrameProvider(assetLibrary)
        val artifact = try {
            previewPipeline.renderPreview(
                project = project,
                trust = trust,
                audioTracks = narration.chunks,
                destination = destination,
                assetFrameProvider = assetFrameProvider
            )
        } finally {
            assetFrameProvider.close()
        }
        val saved = previewArtifactStore.save(artifact)
        Result.success(
            buildString {
                appendLine("[REAL LOCAL REVIEW MP4 GENERATED]")
                appendLine("Project: $projectId")
                appendLine("Output: ${saved.file.absolutePath}")
                appendLine("Media: ${saved.width}x${saved.height} H.264 + AAC stereo")
                appendLine("Duration: ${saved.durationMillis} ms")
                appendLine("File bytes: ${saved.file.length()}")
                appendLine("SHA-256: ${saved.sha256}")
                appendLine("Timeline SHA-256: ${saved.timelineSha256}")
                appendLine("Visual source: hash-verified imported video assets where selected, plus built-in procedural scenes.")
                appendLine("Audio source: verified narration WAV only; no music, ambience or SFX stems are attached yet.")
                appendLine("Final export remains locked until the owner reviews this exact preview and all evidence/rights gates pass.")
                append("Preview metadata is encrypted and can be reloaded by the Preview/Export screen.")
            }
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private companion object {
        val WORKFLOW_ID = Regex("(?m)^WORKFLOW:[ \\t]*([A-Za-z0-9._-]{4,64})[ \\t]*$")
    }
}
