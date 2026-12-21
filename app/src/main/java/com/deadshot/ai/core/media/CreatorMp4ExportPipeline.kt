package com.deadshot.ai.core.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.max

/** Owner-approved preview proof, bound to the exact project and timeline revision. */
data class CreatorPreviewApproval(
    val projectId: String,
    val timelineSha256: String,
    val previewFile: File,
    val previewSha256: String,
    val ownerConfirmed: Boolean,
    val approvedAtEpochMs: Long
)

data class CreatorMp4ExportResult(
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val width: Int,
    val height: Int,
    val frameRate: Int,
    val durationMillis: Long,
    val videoCodec: String,
    val audioCodec: String,
    val videoEncoder: String,
    val audioEncoder: String,
    val audioSampleRate: Int,
    val audioChannels: Int,
    val audioPeakDbfs: Float = Float.NEGATIVE_INFINITY,
    val audioRmsDbfs: Float = Float.NEGATIVE_INFINITY,
    val audioClippedSamples: Long = 0L,
    val audioSilentFrames: Long = 0L,
    val audioIntegratedLufs: Double = Double.NEGATIVE_INFINITY,
    val audioTruePeakDbtp: Double = Double.NEGATIVE_INFINITY
)

/**
 * End-to-end local export coordinator:
 * 1) validates the frame timeline and owner-approved preview receipt;
 * 2) streams narration/music/ambience/SFX into a PCM WAV mix;
 * 3) encodes that mix as AAC-LC;
 * 4) renders and encodes one Canvas frame at a time as H.264;
 * 5) remuxes both streams, probes the actual output and atomically commits the final MP4.
 *
 * This class does not perform research, generate missing footage, invent audio or publish files.
 */
class CreatorMp4ExportPipeline(
    private val pcmMixer: CreatorPcmAudioMixer = CreatorPcmAudioMixer(),
    private val aacEncoder: AndroidCreatorAacEncoder = AndroidCreatorAacEncoder(),
    private val videoEncoder: AndroidCreatorVideoEncoder = AndroidCreatorVideoEncoder(),
    private val mp4Muxer: AndroidCreatorMp4Muxer = AndroidCreatorMp4Muxer(),
    private val mediaProbe: CreatorVideoMediaProbe = AndroidCreatorVideoMediaProbe()
) {
    suspend fun exportFinal(
        project: CreatorTimelineProject,
        trust: CreatorTimelineTrustContext,
        audioTracks: List<CreatorAudioMixTrack>,
        approval: CreatorPreviewApproval,
        destination: File,
        assetFrameProvider: CreatorTimelineAssetFrameProvider? = null,
        onProgress: ((stage: String, completed: Long, total: Long) -> Unit)? = null
    ): CreatorMp4ExportResult = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        require(approval.ownerConfirmed) { "Final render is locked until the owner approves the preview." }
        require(approval.projectId == project.id) { "Preview approval belongs to a different Creator project." }
        require(approval.approvedAtEpochMs > 0L && approval.approvedAtEpochMs <= System.currentTimeMillis()) {
            "Preview approval timestamp is invalid."
        }
        val timelineJson = CreatorTimelineProjectCodec.encode(project)
        val timelineHash = sha256(timelineJson.toByteArray(Charsets.UTF_8))
        require(approval.timelineSha256.equals(timelineHash, ignoreCase = true)) {
            "Timeline changed after preview approval. Render a new preview and approve that revision."
        }
        require(approval.previewFile.isFile && approval.previewFile.canRead()) {
            "The approved preview file is missing or unreadable."
        }
        require(sha256(approval.previewFile).equals(approval.previewSha256, ignoreCase = true)) {
            "Preview checksum does not match the approved preview receipt."
        }
        require(approval.previewFile.length() > MIN_PREVIEW_BYTES) {
            "The approved preview file is empty or incomplete."
        }

        val validation = CreatorTimelineValidator.validate(project, trust)
        require(validation.mayRenderFinal) {
            "Timeline is not approved for final export: " +
                (validation.blockers + validation.warnings).joinToString { "${it.code} (${it.subjectId})" }
        }
        require(audioTracks.isNotEmpty() && audioTracks.any { it.role == CreatorAudioRole.NARRATION }) {
            "Final documentary export requires a real narration WAV track."
        }
        require(project.canvas.width <= MAX_LONG_EDGE && project.canvas.height <= MAX_LONG_EDGE &&
            minOf(project.canvas.width, project.canvas.height) <= MAX_SHORT_EDGE) {
            "Canvas exceeds the 2K export ceiling."
        }

        val target = destination.canonicalFile
        require(target.extension.equals("mp4", ignoreCase = true)) {
            "Final video output must use the MP4 extension."
        }
        val parent = target.parentFile ?: throw IOException("Invalid final video destination.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create final video directory.")
        require(parent.isDirectory && parent.canWrite()) { "Final video directory is not writable." }
        require(target != approval.previewFile.canonicalFile) { "Final MP4 cannot overwrite its approved preview." }
        require(audioTracks.none { it.file.canonicalFile == target }) {
            "Final MP4 cannot overwrite an audio source file."
        }

        val canvas = project.canvas
        val fps = canvas.frameRateNumerator.toDouble() / canvas.frameRateDenominator
        val expectedDurationMs = (project.durationFrames * 1_000.0 / fps).toLong()
        val targetAudioFrames = (project.durationFrames.toDouble() *
            TARGET_AUDIO_RATE * canvas.frameRateDenominator / canvas.frameRateNumerator).toLong()
        require(targetAudioFrames > 0L) { "Project duration is too short for audio export." }

        val cappedTracks = audioTracks.map { track ->
            require(track.startFrame < targetAudioFrames) {
                "Audio track '${track.file.name}' starts after the video timeline ends."
            }
            track.copy(maxDurationFrames = targetAudioFrames - track.startFrame)
        }
        val narrationCoverage = cappedTracks.filter { it.role == CreatorAudioRole.NARRATION }.maxOf { track ->
            val wav = CreatorPcmWavReader.inspect(track.file)
            track.startFrame + kotlin.math.ceil(
                wav.frameCount.toDouble() * TARGET_AUDIO_RATE / wav.sampleRate
            ).toLong()
        }
        require(narrationCoverage >= targetAudioFrames - TARGET_AUDIO_RATE / 2L) {
            "Narration WAV ends more than 500 ms before the documentary timeline. Complete narration before export."
        }

        val targetBitrate = (canvas.width.toLong() * canvas.height * fps * VIDEO_BITS_PER_PIXEL_FRAME)
            .toLong().coerceIn(MIN_VIDEO_BITRATE, MAX_VIDEO_BITRATE)
        val estimatedVideoBytes = targetBitrate * expectedDurationMs / 8_000L
        val estimatedAudioBytes = STEREO_AUDIO_BITRATE * expectedDurationMs / 8_000L
        val requiredSpace = estimatedVideoBytes * 2L + estimatedAudioBytes * 2L + MIN_FREE_SPACE_BYTES
        require(parent.usableSpace >= requiredSpace) {
            "Not enough free storage for a safe video export and temporary streams. Required about ${requiredSpace / (1024 * 1024)} MiB."
        }

        val audioWav = File.createTempFile(".deadshot-mix-", ".wav", parent)
        val masteredWav = File.createTempFile(".deadshot-mastered-", ".wav", parent)
        val audioMp4 = File.createTempFile(".deadshot-aac-", ".mp4", parent)
        val videoMp4 = File.createTempFile(".deadshot-avc-", ".mp4", parent)
        val muxedMp4 = File.createTempFile(".deadshot-final-", ".mp4", parent)

        try {
            context.ensureActive()
            onProgress?.invoke("AUDIO MIX", 0L, 1L)
            val mixResult = pcmMixer.mixToWav(
                tracks = cappedTracks,
                destination = audioWav,
                outputSampleRate = TARGET_AUDIO_RATE,
                outputChannels = TARGET_AUDIO_CHANNELS,
                onProgress = { completed, total -> onProgress?.invoke("AUDIO MIX", completed, total) },
                checkActive = { context.ensureActive() }
            )
            context.ensureActive()
            require(mixResult.frameCount >= targetAudioFrames - TARGET_AUDIO_RATE / 2L) {
                "Mixed soundtrack is shorter than the documentary timeline."
            }

            onProgress?.invoke("AUDIO MASTER", 0L, mixResult.dataBytes * 2L)
            val mastered = CreatorPcmLoudnessMaster().masterToWav(
                source = audioWav, destination = masteredWav, targetLufs = -14.0,
                truePeakCeilingDbtp = -1.0,
                checkActive = { context.ensureActive() },
                onProgress = { completed, total -> onProgress?.invoke("AUDIO MASTER", completed, total) }
            )
            require(mastered.after.truePeakDbtp <= -0.90) { "Final audio true-peak mastering did not meet the requested ceiling." }
            val audioQc = CreatorPcmAudioAnalyzer().analyze(masteredWav) { context.ensureActive() }
            require(audioQc.clippedSampleCount == 0L && audioQc.samplePeak <= 0.90f) {
                "Final audio QC failed: clipped=${audioQc.clippedSampleCount}, peak=${audioQc.peakDbfs} dBFS."
            }
            context.ensureActive()

            onProgress?.invoke("AAC ENCODE", 0L, mixResult.frameCount)
            val aac = aacEncoder.encodePcmWav(masteredWav, audioMp4)
            context.ensureActive()
            require(aac.sampleRate == TARGET_AUDIO_RATE && aac.channels == TARGET_AUDIO_CHANNELS) {
                "AAC encoder changed the requested audio format."
            }
            onProgress?.invoke("AAC ENCODE", aac.inputFrames, aac.inputFrames)

            val renderer = CreatorTimelineCanvasRenderer(assetFrameProvider)
            onProgress?.invoke("VIDEO RENDER", 0L, project.durationFrames)
            val video = videoEncoder.encode(
                project = project,
                destination = videoMp4,
                renderer = renderer,
                trust = trust,
                checkActive = { context.ensureActive() },
                onFrame = { completed, total -> onProgress?.invoke("VIDEO RENDER", completed, total) }
            )
            context.ensureActive()
            onProgress?.invoke("MP4 MUX", 0L, 1L)
            val mux = mp4Muxer.mux(video.file, aac.file, muxedMp4)
            require(mux.videoMime == "video/avc" && mux.audioMime == "audio/mp4a-latm") {
                "Final muxer returned unexpected codecs: ${mux.videoMime} / ${mux.audioMime}."
            }

            context.ensureActive()
            onProgress?.invoke("FINAL QC", 0L, 1L)
            val facts = mediaProbe.inspect(muxedMp4)
            require(facts.width == canvas.width && facts.height == canvas.height) {
                "Final MP4 dimensions do not match the approved timeline."
            }
            require(facts.width <= MAX_LONG_EDGE && facts.height <= MAX_LONG_EDGE &&
                minOf(facts.width, facts.height) <= MAX_SHORT_EDGE) {
                "Final MP4 exceeds the 2K export ceiling."
            }
            require(facts.videoMime == "video/avc" && facts.audioMime == "audio/mp4a-latm") {
                "Final MP4 is missing its H.264 or AAC track."
            }
            require(kotlin.math.abs(facts.durationMillis - expectedDurationMs) <= DURATION_TOLERANCE_MS) {
                "Final MP4 duration differs from the timeline by more than the accepted frame tolerance."
            }
            require(kotlin.math.abs(facts.frameRate - fps) <= 0.5) {
                "Final MP4 frame rate differs from the approved timeline."
            }
            require(facts.audioSampleRate == TARGET_AUDIO_RATE && facts.audioChannelCount == TARGET_AUDIO_CHANNELS) {
                "Final MP4 audio track does not match the required 48 kHz stereo export profile."
            }
            require(muxedMp4.isFile && muxedMp4.length() > MIN_FINAL_MP4_BYTES) {
                "Final MP4 failed the minimum media-file integrity check."
            }

            try {
                java.nio.file.Files.move(
                    muxedMp4.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                java.nio.file.Files.move(
                    muxedMp4.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }

            val result = CreatorMp4ExportResult(
                file = target,
                sizeBytes = target.length(),
                sha256 = sha256(target),
                width = facts.width,
                height = facts.height,
                frameRate = facts.frameRate,
                durationMillis = facts.durationMillis,
                videoCodec = facts.videoMime,
                audioCodec = facts.audioMime,
                videoEncoder = video.codecName,
                audioEncoder = aac.codecName,
                audioSampleRate = facts.audioSampleRate,
                audioChannels = facts.audioChannelCount,
                audioPeakDbfs = audioQc.peakDbfs,
                audioRmsDbfs = audioQc.rmsDbfs,
                audioClippedSamples = audioQc.clippedSampleCount,
                audioSilentFrames = audioQc.silentFrameCount,
                audioIntegratedLufs = mastered.after.integratedLufs,
                audioTruePeakDbtp = mastered.after.truePeakDbtp
            )
            onProgress?.invoke("COMPLETE", 1L, 1L)
            result
        } finally {
            audioWav.delete()
            masteredWav.delete()
            audioMp4.delete()
            videoMp4.delete()
            muxedMp4.delete()
        }
    }

    private fun sha256(file: File): String =
        FileInputStream(file).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(COPY_BUFFER_BYTES)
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
        const val TARGET_AUDIO_RATE = 48_000
        const val TARGET_AUDIO_CHANNELS = 2
        const val STEREO_AUDIO_BITRATE = 160_000L
        const val VIDEO_BITS_PER_PIXEL_FRAME = 0.12
        const val MIN_VIDEO_BITRATE = 1_500_000L
        const val MAX_VIDEO_BITRATE = 18_000_000L
        const val MAX_LONG_EDGE = 2_560
        const val MAX_SHORT_EDGE = 1_440
        const val MIN_FREE_SPACE_BYTES = 128L * 1024L * 1024L
        const val MIN_PREVIEW_BYTES = 1_024L
        const val MIN_FINAL_MP4_BYTES = 4_096L
        const val DURATION_TOLERANCE_MS = 1_500L
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
