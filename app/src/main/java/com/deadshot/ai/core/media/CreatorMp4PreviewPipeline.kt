package com.deadshot.ai.core.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.roundToInt

data class CreatorPreviewArtifact(
    val projectId: String,
    val timelineSha256: String,
    val file: File,
    val sha256: String,
    val width: Int,
    val height: Int,
    val durationMillis: Long,
    val createdAtEpochMs: Long,
    val warnings: List<String>
) {
    /** Called only from an explicit owner-facing approval control after preview playback/review. */
    fun approveByOwner(): CreatorPreviewApproval {
        require(file.isFile && file.length() > MIN_PREVIEW_BYTES) {
            "The preview artifact is missing or incomplete."
        }
        require(sha256(file).equals(sha256, ignoreCase = true)) {
            "The preview file changed after it was rendered."
        }
        return CreatorPreviewApproval(
            projectId = projectId,
            timelineSha256 = timelineSha256,
            previewFile = file,
            previewSha256 = sha256,
            ownerConfirmed = true,
            approvedAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun sha256(file: File): String =
        FileInputStream(file).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private companion object {
        const val MIN_PREVIEW_BYTES = 1_024L
    }
}

/**
 * Builds a real low-resolution H.264/AAC MP4 for owner review.
 * It keeps the project's original frame count/timebase and changes only the output canvas,
 * so the approved preview corresponds to the exact timing and timeline hash used by final export.
 */
class CreatorMp4PreviewPipeline(
    private val pcmMixer: CreatorPcmAudioMixer = CreatorPcmAudioMixer(),
    private val aacEncoder: AndroidCreatorAacEncoder = AndroidCreatorAacEncoder(),
    private val videoEncoder: AndroidCreatorVideoEncoder = AndroidCreatorVideoEncoder(),
    private val mp4Muxer: AndroidCreatorMp4Muxer = AndroidCreatorMp4Muxer(),
    private val mediaProbe: CreatorVideoMediaProbe = AndroidCreatorVideoMediaProbe()
) {
    suspend fun renderPreview(
        project: CreatorTimelineProject,
        trust: CreatorTimelineTrustContext,
        audioTracks: List<CreatorAudioMixTrack>,
        destination: File,
        assetFrameProvider: CreatorTimelineAssetFrameProvider? = null,
        maxOutputLongEdge: Int = PREVIEW_LONG_EDGE,
        onProgress: ((stage: String, completed: Long, total: Long) -> Unit)? = null
    ): CreatorPreviewArtifact = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        require(audioTracks.any { it.role == CreatorAudioRole.NARRATION }) {
            "Preview generation requires a real narration WAV track."
        }
        val validation = CreatorTimelineValidator.validate(project, trust)
        require(validation.mayRenderPreview) {
            "Timeline is blocked from preview: " +
                validation.blockers.joinToString { "${it.code} (${it.subjectId})" }
        }
        require(project.canvas.width > 0 && project.canvas.height > 0) {
            "Project canvas dimensions are invalid."
        }

        val originalJson = CreatorTimelineProjectCodec.encode(project)
        val timelineHash = sha256(originalJson.toByteArray(Charsets.UTF_8))
        val target = destination.canonicalFile
        require(target.extension.equals("mp4", ignoreCase = true)) {
            "Preview output must use the MP4 extension."
        }
        val parent = target.parentFile ?: throw IOException("Invalid preview output path.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create preview output directory.")
        require(parent.isDirectory && parent.canWrite()) { "Preview output directory is not writable." }
        require(audioTracks.none { it.file.canonicalFile == target }) {
            "Preview output cannot overwrite an audio source file."
        }

        require(maxOutputLongEdge in 480..1_920) { "Preview long-edge limit must be between 480 and 1920 pixels." }
        val proxyScale = minOf(
            1.0,
            maxOutputLongEdge.toDouble() / maxOf(project.canvas.width, project.canvas.height)
        )
        val previewWidth = evenDimension((project.canvas.width * proxyScale).roundToInt())
        val previewHeight = evenDimension((project.canvas.height * proxyScale).roundToInt())
        val previewProject = project.copy(
            canvas = project.canvas.copy(
                width = previewWidth,
                height = previewHeight,
                safeTopPx = scaleSafe(project.canvas.safeTopPx, project.canvas.height, previewHeight),
                safeRightPx = scaleSafe(project.canvas.safeRightPx, project.canvas.width, previewWidth),
                safeBottomPx = scaleSafe(project.canvas.safeBottomPx, project.canvas.height, previewHeight),
                safeLeftPx = scaleSafe(project.canvas.safeLeftPx, project.canvas.width, previewWidth)
            )
        )
        val targetAudioFrames = (project.durationFrames.toDouble() *
            TARGET_AUDIO_RATE * project.canvas.frameRateDenominator /
            project.canvas.frameRateNumerator).toLong()
        require(targetAudioFrames > 0L) { "Project duration is too short for an audio preview." }
        val cappedTracks = audioTracks.map { track ->
            require(track.startFrame < targetAudioFrames) {
                "Audio track '${track.file.name}' starts after the preview duration."
            }
            track.copy(maxDurationFrames = targetAudioFrames - track.startFrame)
        }

        val durationMs = (project.durationFrames.toDouble() * 1_000.0 *
            project.canvas.frameRateDenominator / project.canvas.frameRateNumerator).toLong()
        val estimatedBytes = (
            previewProject.canvas.width.toLong() * previewProject.canvas.height *
                project.canvas.frameRateNumerator / project.canvas.frameRateDenominator *
                PREVIEW_BITS_PER_PIXEL_FRAME * durationMs / 8_000.0
            ).toLong() + (STEREO_AUDIO_BITRATE * durationMs / 8_000L) + MIN_FREE_SPACE_BYTES
        require(parent.usableSpace >= estimatedBytes * 2L) {
            "Not enough free space for a safe preview render and temporary streams."
        }

        val wav = File.createTempFile(".deadshot-preview-mix-", ".wav", parent)
        val masteredWav = File.createTempFile(".deadshot-preview-mastered-", ".wav", parent)
        val aacMp4 = File.createTempFile(".deadshot-preview-aac-", ".mp4", parent)
        val videoMp4 = File.createTempFile(".deadshot-preview-avc-", ".mp4", parent)
        val muxed = File.createTempFile(".deadshot-preview-final-", ".mp4", parent)

        try {
            context.ensureActive()
            onProgress?.invoke("PREVIEW AUDIO MIX", 0L, 1L)
            val mixed = pcmMixer.mixToWav(
                cappedTracks, wav, TARGET_AUDIO_RATE, TARGET_AUDIO_CHANNELS,
                onProgress = { done, total -> onProgress?.invoke("PREVIEW AUDIO MIX", done, total) },
                checkActive = { context.ensureActive() }
            )
            context.ensureActive()
            require(mixed.frameCount >= targetAudioFrames - TARGET_AUDIO_RATE / 2L) {
                "Narration/audio mix is too short for the preview."
            }

            onProgress?.invoke("PREVIEW MASTER", 0L, mixed.dataBytes * 2L)
            val mastered = CreatorPcmLoudnessMaster().masterToWav(
                source = wav,
                destination = masteredWav,
                targetLufs = -14.0,
                truePeakCeilingDbtp = -1.0,
                checkActive = { context.ensureActive() },
                onProgress = { done, total -> onProgress?.invoke("PREVIEW MASTER", done, total) }
            )
            require(mastered.after.truePeakDbtp <= -0.90) { "Preview mastering did not meet the requested true-peak ceiling." }
            val audioQc = CreatorPcmAudioAnalyzer().analyze(masteredWav) { context.ensureActive() }
            require(audioQc.clippedSampleCount == 0L && audioQc.samplePeak <= 0.90f) {
                "Preview audio QC failed: clipped=${audioQc.clippedSampleCount}, peak=${audioQc.peakDbfs} dBFS."
            }
            context.ensureActive()

            onProgress?.invoke("PREVIEW AAC", 0L, mixed.frameCount)
            val aac = aacEncoder.encodePcmWav(masteredWav, aacMp4)
            onProgress?.invoke("PREVIEW AAC", aac.inputFrames, aac.inputFrames)
            context.ensureActive()

            val renderer = CreatorTimelineCanvasRenderer(assetFrameProvider)
            onProgress?.invoke("PREVIEW FRAMES", 0L, project.durationFrames)
            val video = videoEncoder.encode(
                project = previewProject,
                destination = videoMp4,
                renderer = renderer,
                trust = trust,
                checkActive = { context.ensureActive() },
                onFrame = { done, total -> onProgress?.invoke("PREVIEW FRAMES", done, total) }
            )
            context.ensureActive()
            mp4Muxer.mux(video.file, aac.file, muxed)

            val facts = mediaProbe.inspect(muxed)
            require(facts.width == previewProject.canvas.width && facts.height == previewProject.canvas.height) {
                "Preview MP4 dimensions do not match the proxy canvas."
            }
            require(facts.videoMime == "video/avc" && facts.audioMime == "audio/mp4a-latm") {
                "Preview MP4 must contain both H.264 video and AAC audio."
            }
            require(kotlin.math.abs(facts.durationMillis - durationMs) <= DURATION_TOLERANCE_MS) {
                "Preview MP4 duration differs from the timeline."
            }
            val expectedFps = project.canvas.frameRateNumerator.toDouble() / project.canvas.frameRateDenominator
            require(kotlin.math.abs(facts.frameRate - expectedFps) <= 0.5) {
                "Preview MP4 frame rate differs from the timeline."
            }
            require(facts.audioSampleRate == TARGET_AUDIO_RATE && facts.audioChannelCount == TARGET_AUDIO_CHANNELS) {
                "Preview MP4 audio track does not match the required 48 kHz stereo profile."
            }
            require(muxed.isFile && muxed.length() > MIN_PREVIEW_BYTES) {
                "Preview MP4 is empty or incomplete."
            }
            try {
                java.nio.file.Files.move(
                    muxed.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                java.nio.file.Files.move(
                    muxed.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }

            CreatorPreviewArtifact(
                projectId = project.id,
                timelineSha256 = timelineHash,
                file = target,
                sha256 = sha256(target),
                width = facts.width,
                height = facts.height,
                durationMillis = facts.durationMillis,
                createdAtEpochMs = System.currentTimeMillis(),
                warnings = validation.warnings.map { "${it.code}: ${it.message}" }
            )
        } finally {
            wav.delete()
            masteredWav.delete()
            aacMp4.delete()
            videoMp4.delete()
            muxed.delete()
        }
    }

    private fun evenDimension(value: Int): Int {
        val safe = value.coerceAtLeast(2)
        return if (safe % 2 == 0) safe else safe - 1
    }

    private fun scaleSafe(value: Int, sourceSize: Int, targetSize: Int): Int =
        (value.toDouble() * targetSize / sourceSize).roundToInt().coerceAtLeast(0)

    private fun sha256(file: File): String =
        FileInputStream(file).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val PREVIEW_LONG_EDGE = 960
        const val PREVIEW_BITS_PER_PIXEL_FRAME = 0.08
        const val TARGET_AUDIO_RATE = 48_000
        const val TARGET_AUDIO_CHANNELS = 2
        const val STEREO_AUDIO_BITRATE = 160_000L
        const val MIN_FREE_SPACE_BYTES = 96L * 1024L * 1024L
        const val MIN_PREVIEW_BYTES = 1_024L
        const val DURATION_TOLERANCE_MS = 1_500L
    }
}
