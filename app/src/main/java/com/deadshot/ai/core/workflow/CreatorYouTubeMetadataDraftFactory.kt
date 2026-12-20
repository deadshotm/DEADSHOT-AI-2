package com.deadshot.ai.core.workflow

import com.deadshot.ai.core.media.CreatorResearchEvidence
import com.deadshot.ai.core.media.CreatorTimelineProject

/**
 * Produces a conservative editable metadata draft from saved timeline/evidence only.
 * It never invents sources, factual claims, or chapter times: chapter times are derived
 * from authored beat frames and scene labels from authored headline/supporting text.
 */
object CreatorYouTubeMetadataDraftFactory {
    fun create(
        project: CreatorTimelineProject,
        evidence: List<CreatorResearchEvidence>,
        language: String = "en",
        categoryId: String = "27",
        madeForKids: Boolean = false
    ): CreatorYouTubeMetadata {
        require(project.durationFrames > 0L)
        val fps = project.canvas.frameRateNumerator.toDouble() /
            project.canvas.frameRateDenominator.coerceAtLeast(1).toDouble()
        require(fps > 0.0)
        val title = project.title.trim().take(100).ifBlank { "Untitled documentary" }
        val verified = evidence.filter {
            it.status.name == "VERIFIED" && !it.sourceUrl.isBlank() && !it.supportingExcerpt.isBlank()
        }
        val references = verified.distinctBy { it.sourceUrl }.take(40)
        val durationSeconds = (project.durationFrames / fps).toLong().coerceAtLeast(1L)
        val description = buildString {
            append(title)
            append("\n\nA science and education video produced with DEADSHOT AI for The Cosmic Lens.")
            append("\n\nIn this video:")
            val points = project.clips.mapNotNull { clip ->
                clip.headlineText?.trim()?.takeIf { it.isNotBlank() }
                    ?: clip.supportingText?.trim()?.takeIf { it.isNotBlank() }
            }.distinct().take(12)
            if (points.isEmpty()) append("\n• Key points will be added after script review.")
            else points.forEach { append("\n• ").append(it.take(180)) }
            append("\n\nReferences reviewed for this project:")
            if (references.isEmpty()) append("\nSources are pending owner review; no references are claimed as verified.")
            else references.forEach { append("\n• ").append(it.sourceTitle.take(180)).append(" — ").append(it.sourceUrl) }
            append("\n\nChapters are generated from the saved scene timeline and should be reviewed before upload.")
        }.take(5_000)

        val sceneClips = project.clips.filter {
            !it.headlineText.isNullOrBlank() || !it.supportingText.isNullOrBlank()
        }.sortedBy { it.startFrame }
        val chapters = mutableListOf<CreatorYouTubeChapter>()
        chapters += CreatorYouTubeChapter(0L, "Introduction")
        sceneClips.forEach { clip ->
            val seconds = (clip.startFrame / fps).toLong().coerceAtLeast(0L)
            val label = (clip.headlineText ?: clip.supportingText ?: return@forEach)
                .replace(Regex("\\s+"), " ").trim().take(80)
            if (seconds < durationSeconds && label.isNotBlank() &&
                (chapters.isEmpty() || seconds > chapters.last().startSeconds)) {
                chapters += CreatorYouTubeChapter(seconds, label)
            }
        }
        val keyPoints = project.clips.mapNotNull {
            it.headlineText?.trim()?.takeIf(String::isNotBlank)
                ?: it.supportingText?.trim()?.takeIf(String::isNotBlank)
        }.distinct().take(12).ifEmpty { listOf("Key points require script review before publication.") }
        val tags = (listOf("science documentary", "educational video", "The Cosmic Lens") +
            project.title.split(Regex("[^A-Za-z0-9]+")).filter { it.length > 2 }).distinct().take(30)
        val hashtags = listOf("#Science", "#Documentary", "#TheCosmicLens")
        return CreatorYouTubeMetadata(
            title = title,
            description = description,
            hashtags = hashtags,
            tags = tags,
            chapters = chapters,
            keyPoints = keyPoints,
            categoryId = categoryId,
            language = language,
            madeForKids = madeForKids,
            thumbnailPath = null
        )
    }
}
