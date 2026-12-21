package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.media.CreatorAssetRights
import com.deadshot.ai.core.media.CreatorAudioMixTrack
import com.deadshot.ai.core.media.CreatorAudioRole
import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.media.CreatorPcmAudioAnalyzer
import com.deadshot.ai.core.media.CreatorPcmAudioMixer
import com.deadshot.ai.core.media.CreatorPcmLoudnessMaster
import com.deadshot.ai.core.media.CreatorPcmWavReader
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import com.deadshot.ai.core.media.CreatorTimelineAudioTrackResolver
import kotlinx.coroutines.CancellationException
import java.io.File
import java.security.MessageDigest

/**
 * Offline Sound Designer. Narration is sourced from the hash-verified voice manifest.
 * Music/ambience/SFX are sourced only from timeline clips and the trusted asset registry.
 * Every external stem must be a SHA-256 verified WAV with explicit commercial licence evidence.
 * The mixer applies conservative role gains, timeline fades and narration-aware music ducking.
 * Mastering applies BS.1770 K-weighted integrated loudness targeting and 4x true-peak constrained static gain; listening QC remains required.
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
        val licensedStems = if (project == null) emptyList() else CreatorTimelineAudioTrackResolver.resolve(project, CreatorTrustedAssetLibrary(File(projectsRootDirectory, "${project.id}/assets").canonicalFile), OUTPUT_SAMPLE_RATE)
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
        val mastering = CreatorPcmLoudnessMaster().masterToWav(
            source = result.output,
            destination = masteredOutput,
            targetLufs = -14.0,
            truePeakCeilingDbtp = -1.0,
            maxGainDb = 12.0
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
                appendLine("Integrated loudness: ${mastering.before.integratedLufs} → ${mastering.after.integratedLufs} LUFS")
                appendLine("True peak: ${mastering.before.truePeakDbtp} → ${mastering.after.truePeakDbtp} dBTP; ceiling ${mastering.truePeakCeilingDbtp} dBTP")
                appendLine("Static gain: ${mastering.appliedGainDb} dB; LUFS target peak-limited: ${mastering.loudnessTargetLimitedByPeak}")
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
                append("Integrated loudness and 4x true-peak checks are applied; this static-gain master is not a look-ahead limiter or compressor. Audition and final listening QC are still required.")
            }
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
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
        val WORKFLOW_ID = Regex("(?m)^WORKFLOW:[ \\t]*([A-Za-z0-9._-]{4,64})[ \\t]*$")
    }
}
