package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.media.CreatorAssetRights
import com.deadshot.ai.core.media.CreatorAudioMixTrack
import com.deadshot.ai.core.media.CreatorAudioRole
import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.media.CreatorPcmAudioAnalyzer
import com.deadshot.ai.core.media.CreatorPcmAudioMixer
import com.deadshot.ai.core.media.CreatorPcmPeakMaster
import com.deadshot.ai.core.media.CreatorPcmWavReader
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import kotlinx.coroutines.CancellationException
import java.io.File
import java.math.BigInteger
import java.security.MessageDigest

/**
 * Offline Sound Designer. Narration is sourced from the hash-verified voice manifest.
 * Music/ambience/SFX are sourced only from timeline clips and the trusted asset registry.
 * Every external stem must be a SHA-256 verified WAV with explicit commercial licence evidence.
 * The mixer applies conservative role gains, timeline fades and narration-aware music ducking.
 * This is peak mastering, not LUFS/true-peak mastering; listening QC remains required.
 */
class CreatorSoundDesignerSkill(
    private val profile: ProfessionalSkillProfile,
    private val projectsRootDirectory: File,
    private val mixer: CreatorPcmAudioMixer = CreatorPcmAudioMixer(),
    private val timelineStore: CreatorTimelineProjectStore? = null
) : DeadshotSkill {
    override val id: String = profile.id
    override val displayName: String = profile.displayName

    override suspend fun execute(task: BrainTask): Result<String> = try {
        require(task.skillId == id) { "Task skill ID does not match the sound-designer specialist." }
        val projectId = WORKFLOW_ID.find(task.instruction)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Creator workflow ID is missing from the sound-design task.")
        val manifest = CreatorNarrationManifestLoader.loadLatest(
            projectsRoot = projectsRootDirectory,
            projectId = projectId,
            outputSampleRate = OUTPUT_SAMPLE_RATE
        ) ?: throw IllegalStateException(
            "A complete SHA-256 verified offline narration WAV manifest is required before sound design."
        )
        require(manifest.chunks.isNotEmpty()) { "The narration manifest contains no audio tracks." }

        val project = timelineStore?.load(projectId)
        val licensedStems = if (project == null) emptyList() else loadLicensedTimelineStems(project)
        val mixTracks = manifest.chunks + licensedStems.map { it.track }

        val outputDirectory = File(projectsRootDirectory, "$projectId/generated/audio").canonicalFile
        val projectRoot = projectsRootDirectory.canonicalFile
        require(outputDirectory.toPath().startsWith(projectRoot.toPath())) {
            "Sound-design output escaped the app-private project directory."
        }
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IllegalStateException("Could not create the private sound-design output directory.")
        }
        val hasLicensedStems = licensedStems.isNotEmpty()
        val output = File(outputDirectory, if (hasLicensedStems) "soundtrack-mix.wav" else "narration-mix.wav")
        val result = mixer.mixToWav(
            tracks = mixTracks,
            destination = output,
            outputSampleRate = OUTPUT_SAMPLE_RATE,
            outputChannels = OUTPUT_CHANNELS
        )
        require(result.output.isFile && result.output.length() >= 44L + result.dataBytes) {
            "PCM mixer did not produce a complete WAV file."
        }
        val masteredOutput = File(
            outputDirectory,
            if (hasLicensedStems) "soundtrack-master.wav" else "narration-master.wav"
        )
        val mastering = CreatorPcmPeakMaster().normalizeToWav(
            source = result.output,
            destination = masteredOutput,
            targetPeakDbfs = -1.0f,
            maxGain = 4.0f
        )
        val analysis = CreatorPcmAudioAnalyzer().analyze(masteredOutput)
        require(analysis.clippedSampleCount == 0L) {
            "Peak-mastered mix contains clipped PCM samples."
        }
        val digest = sha256(masteredOutput)
        val countByRole = licensedStems.groupingBy { it.role }.eachCount()
        Result.success(
            buildString {
                appendLine("[REAL LOCAL PCM SOUND MIX GENERATED]")
                appendLine("Project: $projectId")
                appendLine("Mix stem: ${result.output.absolutePath}")
                appendLine("Peak-mastered output: ${masteredOutput.absolutePath}")
                appendLine("Format: ${result.sampleRate} Hz · ${result.channels}-channel · 16-bit PCM WAV")
                appendLine("Duration: ${result.durationMillis} ms")
                appendLine("Frames: ${result.frameCount}")
                appendLine("Bytes: ${masteredOutput.length()}")
                appendLine("Peak before: ${mastering.peakBefore}; peak after: ${mastering.peakAfter}; applied gain: ${mastering.appliedGain}")
                appendLine("Measured peak: ${analysis.peakDbfs} dBFS; RMS: ${analysis.rmsDbfs} dBFS; clipped samples: ${analysis.clippedSampleCount}")
                appendLine("SHA-256: $digest")
                appendLine("Verified narration chunks mixed: ${manifest.chunks.size}")
                appendLine("Voice: ${manifest.voiceName}")
                appendLine("Music stems: ${countByRole[CreatorAudioRole.MUSIC] ?: 0}")
                appendLine("Ambience stems: ${countByRole[CreatorAudioRole.AMBIENCE] ?: 0}")
                appendLine("SFX stems: ${countByRole[CreatorAudioRole.SOUND_EFFECT] ?: 0}")
                appendLine("Licensed timeline audio stems mixed: ${licensedStems.size}")
                licensedStems.forEach { stem ->
                    appendLine("RIGHTS-CLEARED STEM: ${stem.record.id} · ${stem.role} · source=${stem.record.sourceReference} · licence=${stem.record.licenseEvidence}")
                }
                if (licensedStems.isEmpty()) {
                    appendLine("Music / ambience / SFX: not attached; no licensed stems were supplied to this run.")
                    appendLine("Rights status: not self-certified; any external stem requires trusted provenance and licence review.")
                } else {
                    appendLine("Role defaults: music 0.22, ambience 0.30, SFX 0.40 × owner audioGain; music is ducked while narration is active.")
                    appendLine("Rights status: every attached external WAV passed the trusted asset registry's SHA-256 and commercial-licence evidence checks.")
                }
                append("This is a peak-mastered PCM mix, not LUFS/true-peak mastering; audition and final listening QC are still required.")
            }
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private data class LicensedStem(
        val track: CreatorAudioMixTrack,
        val role: CreatorAudioRole,
        val record: com.deadshot.ai.core.media.CreatorTrustedAssetRecord
    )

    private fun loadLicensedTimelineStems(project: CreatorTimelineProject): List<LicensedStem> {
        require(project.id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Timeline project ID is invalid." }
        val fpsNumerator = project.canvas.frameRateNumerator
        val fpsDenominator = project.canvas.frameRateDenominator
        require(fpsNumerator > 0 && fpsDenominator > 0 &&
            fpsNumerator.toDouble() / fpsDenominator.toDouble() <= 60.0
        ) { "Timeline frame rate is invalid for audio stem placement." }
        val audioClips = project.clips.filter {
            it.track == CreatorTimelineTrack.MUSIC ||
                it.track == CreatorTimelineTrack.AMBIENCE ||
                it.track == CreatorTimelineTrack.SOUND_EFFECTS
        }
        if (audioClips.isEmpty()) return emptyList()
        val timelineAssets = project.assets.associateBy { it.id }
        require(timelineAssets.size == project.assets.size) { "Timeline contains duplicate asset IDs." }
        val library = CreatorTrustedAssetLibrary(File(projectsRootDirectory, "${project.id}/assets").canonicalFile)

        return audioClips.map { clip ->
            val clipEnd = Math.addExact(clip.startFrame, clip.durationFrames)
            val totalFadeFrames = Math.addExact(clip.audioFadeInFrames, clip.audioFadeOutFrames)
            require(clip.startFrame >= 0L && clip.durationFrames > 0L && clipEnd <= project.durationFrames) {
                "Audio clip ${clip.id} is outside the saved project duration."
            }
            require(clip.audioGain.isFinite() && clip.audioGain in 0f..4f &&
                clip.audioFadeInFrames >= 0L && clip.audioFadeOutFrames >= 0L &&
                totalFadeFrames <= clip.durationFrames
            ) { "Audio clip ${clip.id} has invalid gain or fade settings." }
            require(clip.assetIds.size == 1) {
                "Audio clip ${clip.id} must reference exactly one trusted WAV asset."
            }
            val assetId = clip.assetIds.single()
            val declared = timelineAssets[assetId]
                ?: throw IllegalArgumentException("Audio clip ${clip.id} references an undeclared timeline asset.")
            val record = library.record(assetId)
            require(record.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                !record.licenseEvidence.isNullOrBlank()
            ) { "Audio asset $assetId is not cleared for commercial use with recorded licence evidence." }
            require(record.sha256.equals(declared.sha256, ignoreCase = true) &&
                record.sourceReference == declared.sourceReference
            ) { "Audio asset $assetId does not match its saved timeline provenance/hash." }
            require(record.mimeType == "audio/wav") {
                "Audio asset $assetId is not a WAV file. Compressed audio decoding is not yet part of this offline mixer."
            }
            val file = library.resolve(assetId)
            val format = CreatorPcmWavReader.inspect(file)
            require(format.channels in 1..2 && format.bitsPerSample == 16) {
                "Audio asset $assetId must be 16-bit mono/stereo PCM WAV."
            }
            val role = when (clip.track) {
                CreatorTimelineTrack.MUSIC -> CreatorAudioRole.MUSIC
                CreatorTimelineTrack.AMBIENCE -> CreatorAudioRole.AMBIENCE
                CreatorTimelineTrack.SOUND_EFFECTS -> CreatorAudioRole.SOUND_EFFECT
                else -> error("Unsupported timeline audio role.")
            }
            val roleGain = when (role) {
                CreatorAudioRole.MUSIC -> MUSIC_BASE_GAIN
                CreatorAudioRole.AMBIENCE -> AMBIENCE_BASE_GAIN
                CreatorAudioRole.SOUND_EFFECT -> SFX_BASE_GAIN
                CreatorAudioRole.NARRATION -> 1f
            }
            val gain = (roleGain * clip.audioGain).coerceIn(0f, 4f)
            LicensedStem(
                track = CreatorAudioMixTrack(
                    file = file,
                    role = role,
                    startFrame = timelineFramesToOutputFrames(clip.startFrame, fpsNumerator, fpsDenominator),
                    gain = gain,
                    fadeInFrames = timelineFramesToOutputFrames(clip.audioFadeInFrames, fpsNumerator, fpsDenominator),
                    fadeOutFrames = timelineFramesToOutputFrames(clip.audioFadeOutFrames, fpsNumerator, fpsDenominator),
                    maxDurationFrames = timelineFramesToOutputFrames(clip.durationFrames, fpsNumerator, fpsDenominator)
                ),
                role = role,
                record = record
            )
        }
    }

    private fun timelineFramesToOutputFrames(frames: Long, fpsNumerator: Int, fpsDenominator: Int): Long {
        require(frames >= 0L)
        val denominator = BigInteger.valueOf(fpsNumerator.toLong())
        val numerator = BigInteger.valueOf(frames)
            .multiply(BigInteger.valueOf(OUTPUT_SAMPLE_RATE.toLong()))
            .multiply(BigInteger.valueOf(fpsDenominator.toLong()))
        return numerator.add(denominator.divide(BigInteger.valueOf(2L))).divide(denominator).longValueExact()
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val OUTPUT_SAMPLE_RATE = 48_000
        const val OUTPUT_CHANNELS = 2
        const val MUSIC_BASE_GAIN = 0.22f
        const val AMBIENCE_BASE_GAIN = 0.30f
        const val SFX_BASE_GAIN = 0.40f
        val WORKFLOW_ID = Regex("(?m)^WORKFLOW:[ \\t]*([A-Za-z0-9._-]{4,64})[ \\t]*$")
    }
}
