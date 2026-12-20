package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.media.CreatorNarrationManifestLoader
import com.deadshot.ai.core.media.CreatorPcmAudioMixer
import com.deadshot.ai.core.media.CreatorPcmPeakMaster
import com.deadshot.ai.core.media.CreatorPcmAudioAnalyzer
import kotlinx.coroutines.CancellationException
import java.io.File
import java.security.MessageDigest

/**
 * Real local PCM sound-design stage.
 *
 * It assembles the hash-verified narration WAV chunks into one stereo 48 kHz
 * master stem with the bounded-memory PCM mixer. It deliberately does not invent
 * music, ambience, SFX or licence clearance when no trusted stems are supplied.
 */
class CreatorSoundDesignerSkill(
    private val profile: ProfessionalSkillProfile,
    private val projectsRootDirectory: File,
    private val mixer: CreatorPcmAudioMixer = CreatorPcmAudioMixer()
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

        val outputDirectory = File(projectsRootDirectory, "$projectId/generated/audio").canonicalFile
        val projectRoot = projectsRootDirectory.canonicalFile
        require(outputDirectory.toPath().startsWith(projectRoot.toPath())) {
            "Sound-design output escaped the app-private project directory."
        }
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            throw IllegalStateException("Could not create the private sound-design output directory.")
        }
        val output = File(outputDirectory, "narration-mix.wav")
        val result = mixer.mixToWav(
            tracks = manifest.chunks,
            destination = output,
            outputSampleRate = OUTPUT_SAMPLE_RATE,
            outputChannels = OUTPUT_CHANNELS
        )
        require(result.output.isFile && result.output.length() >= 44L + result.dataBytes) {
            "PCM mixer did not produce a complete WAV file."
        }
        val masteredOutput = File(outputDirectory, "narration-master.wav")
        val mastering = CreatorPcmPeakMaster().normalizeToWav(
            source = result.output,
            destination = masteredOutput,
            targetPeakDbfs = -1.0f,
            maxGain = 4.0f
        )
        val analysis = CreatorPcmAudioAnalyzer().analyze(masteredOutput)
        require(analysis.clippedSampleCount == 0L) {
            "Peak-mastered narration contains clipped PCM samples."
        }
        val digest = sha256(masteredOutput)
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
                appendLine("Music / ambience / SFX: not attached; no licensed stems were supplied to this run.")
                appendLine("Rights status: not self-certified; any external stem requires trusted provenance and licence review.")
                append("This is a peak-mastered narration stem, not LUFS mastering or a claim that the full cinematic soundtrack is complete.")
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
