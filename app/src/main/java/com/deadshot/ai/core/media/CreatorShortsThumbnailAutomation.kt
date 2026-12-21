package com.deadshot.ai.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.deadshot.ai.core.research.CreatorResearchEvidence
import com.deadshot.ai.core.workflow.CreatorYouTubeMetadataDraftFactory
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class CreatorShortExcerpt(
    val index: Int,
    val startFrame: Long,
    val durationFrames: Long,
    val title: String,
    val project: CreatorTimelineProject
)

data class CreatorShortsThumbnailAssets(
    val shortVideos: List<File>,
    val metadataText: File,
    val thumbnails: List<File>,
    val excerpts: List<CreatorShortExcerpt>
)

/**
 * Creates three distinct vertical 1080x1920 Shorts drafts from real timeline excerpts,
 * crops the original narration/audio tracks at source-sample precision, and generates
 * five editable-by-regeneration thumbnail JPG options from actual rendered timeline frames.
 *
 * It never invents footage, claims, source citations or licence clearance. If a selected
 * excerpt cannot be rendered from the trusted timeline, generation fails closed.
 */
class CreatorShortsThumbnailAutomation(
    private val previewPipeline: CreatorMp4PreviewPipeline = CreatorMp4PreviewPipeline()
) {
    suspend fun generate(
        project: CreatorTimelineProject,
        trust: CreatorTimelineTrustContext,
        audioTracks: List<CreatorAudioMixTrack>,
        evidence: List<CreatorResearchEvidence>,
        outputDirectory: File,
        assetFrameProvider: CreatorTimelineAssetFrameProvider? = null,
        shortCount: Int = 3,
        thumbnailCount: Int = 5,
        checkActive: () -> Unit = {},
        onProgress: ((String, Long, Long) -> Unit)? = null
    ): CreatorShortsThumbnailAssets {
        require(shortCount == 3) { "The current delivery contract requires exactly three Shorts." }
        require(thumbnailCount == 3 || thumbnailCount == 5) { "Choose exactly three or five thumbnail options." }
        require(audioTracks.any { it.role == CreatorAudioRole.NARRATION }) { "Verified narration audio is required to create Shorts." }
        val validation = CreatorTimelineValidator.validate(project, trust)
        require(validation.blockers.isEmpty()) {
            "Shorts are blocked by timeline validation: " + validation.blockers.joinToString { it.code }
        }
        val visualClips = project.clips.filter { it.track.isVisual }
        require(visualClips.isNotEmpty()) { "No visual timeline clips exist; the Shorts renderer will not create static-image substitutes." }
        require(project.canvas.frameRateNumerator > 0 && project.canvas.frameRateDenominator > 0)
        require(project.durationFrames > 0L)

        val directory = outputDirectory.canonicalFile
        require(directory.exists() || directory.mkdirs()) { "Could not create Shorts output directory." }
        require(directory.isDirectory && directory.canWrite()) { "Shorts output directory is not writable." }
        require(directory.usableSpace >= MIN_FREE_SPACE_BYTES) { "At least 512 MiB free storage is required for three vertical video drafts." }

        val windows = chooseWindows(project, visualClips)
        require(windows.size == shortCount) { "Could not find three distinct 15–59 second story excerpts with visuals." }
        val generatedShorts = mutableListOf<File>()
        val excerpts = mutableListOf<CreatorShortExcerpt>()
        try {
            windows.forEachIndexed { index, window ->
                checkActive()
                val shortProject = createExcerptProject(project, window.first, window.second, index + 1)
                val shortAudio = cropAudioTracks(audioTracks, window.first, window.second, project)
                require(shortAudio.any { it.role == CreatorAudioRole.NARRATION }) {
                    "Short ${index + 1} has no narration audio in the selected excerpt."
                }
                val shortTitle = deriveTitle(project, shortProject, index + 1)
                val destination = File(directory, "short-${(index + 1).toString().padStart(2, '0')}.mp4")
                onProgress?.invoke("SHORT ${index + 1} / 3", index.toLong(), shortCount.toLong())
                val artifact = previewPipeline.renderPreview(
                    project = shortProject,
                    trust = trust,
                    audioTracks = shortAudio,
                    destination = destination,
                    assetFrameProvider = assetFrameProvider,
                    maxOutputLongEdge = SHORTS_LONG_EDGE,
                    onProgress = { stage, completed, total ->
                        onProgress?.invoke("SHORT ${index + 1}: $stage", completed, total)
                    }
                )
                require(artifact.file.isFile && artifact.width <= SHORTS_LONG_EDGE && artifact.height <= SHORTS_LONG_EDGE) {
                    "Short ${index + 1} did not produce a valid bounded portrait MP4."
                }
                generatedShorts += artifact.file
                excerpts += CreatorShortExcerpt(index + 1, window.first, window.second - window.first, shortTitle, shortProject)
            }

            checkActive()
            val thumbnails = renderThumbnails(project, trust, excerpts, thumbnailCount, directory, assetFrameProvider)
            val metadataFile = writeMetadata(project, evidence, excerpts, thumbnails, directory)
            return CreatorShortsThumbnailAssets(generatedShorts.toList(), metadataFile, thumbnails, excerpts)
        } catch (error: Exception) {
            // Keep successfully generated previews for recovery; never silently delete owner-visible work.
            throw error
        }
    }

    private fun chooseWindows(
        project: CreatorTimelineProject,
        visuals: List<CreatorTimelineClip>
    ): List<Pair<Long, Long>> {
        val fps = project.canvas.frameRateNumerator.toDouble() / project.canvas.frameRateDenominator
        val maxFrames = (MAX_SHORT_SECONDS * fps).toLong().coerceAtLeast(1L)
        val minFrames = (MIN_SHORT_SECONDS * fps).toLong().coerceAtLeast(1L)
        val windowFrames = min(maxFrames, project.durationFrames / 3L)
        require(windowFrames >= minFrames) { "The documentary must be long enough for three distinct 15-second Shorts." }
        val preferredStarts = listOf(0.08, 0.40, 0.72).map { fraction ->
            (project.durationFrames * fraction).toLong().coerceIn(0L, project.durationFrames - windowFrames)
        }
        val beatStarts = project.narrationBeats.map { it.startFrame }
        val windows = preferredStarts.map { target ->
            val snapped = beatStarts.filter { it <= project.durationFrames - windowFrames }
                .minByOrNull { kotlin.math.abs(it - target) } ?: target
            snapped.coerceIn(0L, project.durationFrames - windowFrames)
        }
        val distinct = windows.distinct().sorted()
        require(distinct.size == 3) { "Narration scene boundaries do not provide three separate Shorts excerpts." }
        val output = distinct.map { it to it + windowFrames }
        require(output.zipWithNext().all { (a, b) -> b.first >= a.second - windowFrames / 5L }) {
            "Shorts excerpts overlap too heavily; the timeline needs more distinct scenes."
        }
        output.forEach { (start, end) ->
            require(visuals.any { clip -> overlaps(start, end, clip.startFrame, safeEnd(clip.startFrame, clip.durationFrames)) }) {
                "A selected Shorts excerpt has no visual scene coverage."
            }
        }
        return output
    }

    private fun createExcerptProject(
        source: CreatorTimelineProject,
        startFrame: Long,
        endFrame: Long,
        index: Int
    ): CreatorTimelineProject {
        val selectedBeats = source.narrationBeats.mapNotNull { beat ->
            val end = safeEnd(beat.startFrame, beat.durationFrames)
            val overlapStart = max(startFrame, beat.startFrame)
            val overlapEnd = min(end, endFrame)
            if (overlapEnd <= overlapStart) null else beat.copy(
                id = "s$index-${beat.id.take(48)}",
                startFrame = overlapStart - startFrame,
                durationFrames = overlapEnd - overlapStart
            )
        }
        val beatMap = source.narrationBeats.mapIndexedNotNull { index, beat ->
            val end = safeEnd(beat.startFrame, beat.durationFrames)
            if (overlaps(startFrame, endFrame, beat.startFrame, end)) beat.id to selectedBeats[indexSafeIndex(index, source.narrationBeats, startFrame, endFrame)].id else null
        }.toMap()
        val selectedClips = source.clips.filter { it.track.isVisual }.mapNotNull { clip ->
            val clipEnd = safeEnd(clip.startFrame, clip.durationFrames)
            val overlapStart = max(startFrame, clip.startFrame)
            val overlapEnd = min(endFrame, clipEnd)
            if (overlapEnd <= overlapStart) null else clip.copy(
                id = "s$index-${clip.id.take(48)}",
                startFrame = overlapStart - startFrame,
                durationFrames = overlapEnd - overlapStart,
                beatIds = clip.beatIds.mapNotNull { beatMap[it] },
                assetIds = clip.assetIds
            )
        }
        require(selectedClips.isNotEmpty()) { "No visual clips overlap the selected Shorts excerpt." }
        val ids = selectedClips.map { it.id }.toSet()
        val assetIds = selectedClips.flatMap { it.assetIds }.toSet()
        val assets = source.assets.filter { it.id in assetIds }
        val dataVisuals = source.dataVisuals.mapNotNull { visual ->
            val mappedClip = selectedClips.firstOrNull { it.id.endsWith(visual.clipId.take(48)) }
            mappedClip?.let { visual.copy(clipId = it.id) }
        }
        return CreatorTimelineProject(
            id = "short-${UUID.randomUUID().toString().take(12)}",
            title = source.title,
            canvas = CreatorTimelineCanvas(
                width = 1_080,
                height = 1_920,
                frameRateNumerator = source.canvas.frameRateNumerator,
                frameRateDenominator = source.canvas.frameRateDenominator,
                safeTopPx = 72,
                safeBottomPx = 112,
                safeLeftPx = 56,
                safeRightPx = 56
            ),
            durationFrames = endFrame - startFrame,
            primaryNarratorId = source.primaryNarratorId,
            narrationBeats = selectedBeats,
            assets = assets,
            clips = selectedClips,
            dataVisuals = dataVisuals
        )
    }

    private fun indexSafeIndex(
        originalIndex: Int,
        beats: List<CreatorNarrationBeat>,
        start: Long,
        end: Long
    ): Int {
        val beat = beats[originalIndex]
        val beatEnd = safeEnd(beat.startFrame, beat.durationFrames)
        val selectedBefore = beats.take(originalIndex).count {
            overlaps(start, end, it.startFrame, safeEnd(it.startFrame, it.durationFrames))
        }
        return selectedBefore.coerceAtMost(beats.count {
            overlaps(start, end, it.startFrame, safeEnd(it.startFrame, it.durationFrames))
        } - 1)
    }

    private fun cropAudioTracks(
        tracks: List<CreatorAudioMixTrack>,
        startFrame: Long,
        endFrame: Long,
        project: CreatorTimelineProject
    ): List<CreatorAudioMixTrack> {
        val outputRate = 48_000
        val startAudio = (startFrame.toDouble() * outputRate * project.canvas.frameRateDenominator /
            project.canvas.frameRateNumerator).toLong()
        val endAudio = (endFrame.toDouble() * outputRate * project.canvas.frameRateDenominator /
            project.canvas.frameRateNumerator).toLong()
        return tracks.mapNotNull { track ->
            val format = CreatorPcmWavReader.inspect(track.file)
            val sourceOffset = track.sourceStartFrame
            val remaining = (format.frameCount - sourceOffset).coerceAtLeast(0L)
            val naturalDuration = ceil(remaining.toDouble() * outputRate / format.sampleRate).toLong()
            val trackStart = track.startFrame
            val trackEnd = trackStart + min(track.maxDurationFrames ?: naturalDuration, naturalDuration)
            val overlapStart = max(startAudio, trackStart)
            val overlapEnd = min(endAudio, trackEnd)
            if (overlapEnd <= overlapStart) null else {
                val deltaOutputFrames = overlapStart - trackStart
                val sourceAdvance = (deltaOutputFrames.toDouble() * format.sampleRate / outputRate).toLong()
                val remainingOutput = overlapEnd - overlapStart
                track.copy(
                    startFrame = overlapStart - startAudio,
                    maxDurationFrames = remainingOutput,
                    sourceStartFrame = sourceOffset + sourceAdvance,
                    fadeInFrames = if (overlapStart == trackStart) track.fadeInFrames else 0L,
                    fadeOutFrames = if (overlapEnd == trackEnd) track.fadeOutFrames else 0L
                )
            }
        }
    }

    private fun deriveTitle(project: CreatorTimelineProject, excerpt: CreatorTimelineProject, index: Int): String {
        val sourceText = excerpt.clips.mapNotNull { it.headlineText?.takeIf(String::isNotBlank) }
            .firstOrNull() ?: excerpt.clips.mapNotNull { it.supportingText?.takeIf(String::isNotBlank) }.firstOrNull()
        return (sourceText ?: "${project.title} · Key idea $index")
            .replace(Regex("\\s+"), " ").trim().take(100)
    }

    private fun renderThumbnails(
        project: CreatorTimelineProject,
        trust: CreatorTimelineTrustContext,
        excerpts: List<CreatorShortExcerpt>,
        count: Int,
        directory: File,
        provider: CreatorTimelineAssetFrameProvider?
    ): List<File> {
        val renderer = CreatorTimelineCanvasRenderer(provider)
        val output = mutableListOf<File>()
        val variants = listOf(
            ThumbnailStyle(0xD5000715.toInt(), 0.56f, 0.82f, true),
            ThumbnailStyle(0xB5001730.toInt(), 0.68f, 0.18f, false),
            ThumbnailStyle(0xC000101D.toInt(), 0.50f, 0.50f, true),
            ThumbnailStyle(0xC0150715.toInt(), 0.74f, 0.76f, false),
            ThumbnailStyle(0xB5000D22.toInt(), 0.34f, 0.22f, true)
        )
        repeat(count) { index ->
            val excerpt = excerpts[index % excerpts.size]
            val frame = excerpt.startFrame + (excerpt.durationFrames / 3L)
            renderer.renderFrame(project, frame.coerceAtMost(project.durationFrames - 1L), trust).use { rendered ->
                val bitmap = Bitmap.createBitmap(1_280, 720, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    val source = rendered.bitmap
                    val sourceAspect = source.width.toFloat() / source.height.toFloat()
                    val targetAspect = 1_280f / 720f
                    val src = if (sourceAspect > targetAspect) {
                        val width = (source.height * targetAspect).toInt().coerceIn(1, source.width)
                        val left = (source.width - width) / 2
                        Rect(left, 0, left + width, source.height)
                    } else {
                        val height = (source.width / targetAspect).toInt().coerceIn(1, source.height)
                        val top = (source.height - height) / 2
                        Rect(0, top, source.width, top + height)
                    }
                    canvas.drawBitmap(source, src, Rect(0, 0, 1_280, 720), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    val style = variants[index]
                    val overlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = LinearGradient(0f, 0f, 1_280f, 720f,
                            style.overlayColor, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, 0f, 1_280f, 720f, overlay)
                    val headline = deriveTitle(project, excerpt.project, excerpt.index)
                    drawThumbnailText(canvas, headline, style)
                    val file = File(directory, "thumbnail-${(index + 1).toString().padStart(2, '0')}.jpg")
                    FileOutputStream(file).use { stream ->
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)) { "Could not encode thumbnail image." }
                        stream.flush()
                    }
                    output += file
                } finally {
                    bitmap.recycle()
                }
            }
        }
        return output
    }

    private fun drawThumbnailText(canvas: Canvas, title: String, style: ThumbnailStyle) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 76f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setShadowLayer(6f, 2f, 3f, Color.BLACK)
        }
        val maxWidth = 1_050f
        val words = title.split(Regex("\\s+"))
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val proposed = if (current.isBlank()) word else "$current $word"
            if (paint.measureText(proposed) <= maxWidth || current.isBlank()) current = proposed
            else {
                lines += current
                current = word
            }
            if (lines.size == 2) break
        }
        if (current.isNotBlank() && lines.size < 3) lines += current
        val visible = lines.take(3)
        val lineHeight = 84f
        val startY = when {
            style.centered -> 360f - (visible.size - 1) * lineHeight / 2f
            style.upperPlacement -> 180f
            else -> 560f - (visible.size - 1) * lineHeight
        }
        if (!style.upperPlacement) {
            val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(31, 197, 255); strokeWidth = 8f }
            canvas.drawLine(74f, startY - 54f, 330f, startY - 54f, bar)
        }
        visible.forEachIndexed { index, line -> canvas.drawText(line.take(36), 74f, startY + index * lineHeight, paint) }
    }

    private data class ThumbnailStyle(
        val overlayColor: Int,
        val focalX: Float,
        val focalY: Float,
        val centered: Boolean,
        val upperPlacement: Boolean = false
    )

    private fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        aStart < bEnd && bStart < aEnd

    private fun safeEnd(start: Long, duration: Long): Long {
        require(start >= 0L && duration > 0L)
        return Math.addExact(start, duration)
    }

    private fun writeMetadata(
        project: CreatorTimelineProject,
        evidence: List<CreatorResearchEvidence>,
        excerpts: List<CreatorShortExcerpt>,
        thumbnails: List<File>,
        directory: File
    ): File {
        val longMetadata = CreatorYouTubeMetadataDraftFactory.create(project, evidence)
        val verified = evidence.filter { it.status == com.deadshot.ai.core.media.CreatorClaimReviewStatus.VERIFIED }
        val file = File(directory, "Creator-Metadata.txt")
        val text = buildString {
            appendLine("THE COSMIC LENS — FINAL VIDEO METADATA")
            appendLine("Title: ${longMetadata.title}")
            appendLine("Description:")
            appendLine(longMetadata.youtubeDescription())
            appendLine("Hashtags: ${longMetadata.hashtags.joinToString(" ")}")
            appendLine("Tags: ${longMetadata.tags.joinToString(", ")}")
            appendLine()
            excerpts.forEach { excerpt ->
                appendLine("SHORT ${excerpt.index} METADATA")
                appendLine("Title: ${deriveTitle(project, excerpt.project, excerpt.index)}")
                appendLine("Description: A short science documentary excerpt from ${project.title}. Explore the full documentary on The Cosmic Lens.")
                appendLine("Hashtags: #Science #Shorts #TheCosmicLens")
                appendLine()
            }
            appendLine("VERIFIED SOURCE REFERENCES")
            if (verified.isEmpty()) appendLine("No evidence record is marked VERIFIED. Publication must remain on hold until material claims are sourced and reviewed.")
            verified.distinctBy { it.sourceUrl }.forEach { item ->
                appendLine("- ${item.sourceTitle} — ${item.sourceUrl}")
            }
            appendLine()
            appendLine("THUMBNAILS")
            thumbnails.forEachIndexed { index, thumb -> appendLine("${index + 1}. ${thumb.name}") }
            appendLine()
            appendLine("Metadata is a draft; review titles, factual sources, audience declaration and platform policy before publishing.")
        }
        FileOutputStream(file).use { stream ->
            stream.write(text.toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
        return file
    }

    private fun indexSafeIndex(
        originalIndex: Int,
        beats: List<CreatorNarrationBeat>,
        start: Long,
        end: Long
    ): Int {
        val beat = beats[originalIndex]
        val beatEnd = safeEnd(beat.startFrame, beat.durationFrames)
        val selectedBefore = beats.take(originalIndex).count {
            overlaps(start, end, it.startFrame, safeEnd(it.startFrame, it.durationFrames))
        }
        return selectedBefore.coerceAtMost(beats.count {
            overlaps(start, end, it.startFrame, safeEnd(it.startFrame, it.durationFrames))
        } - 1)
    }

    private companion object {
        const val SHORTS_LONG_EDGE = 1_920
        const val MIN_SHORT_SECONDS = 15
        const val MAX_SHORT_SECONDS = 59
        const val MIN_FREE_SPACE_BYTES = 512L * 1024L * 1024L
    }
}
