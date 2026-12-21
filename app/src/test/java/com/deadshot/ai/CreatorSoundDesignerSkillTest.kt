package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.skills.CreatorSoundDesignerSkill
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.media.CreatorAssetRights
import com.deadshot.ai.core.media.CreatorTimelineAsset
import com.deadshot.ai.core.media.CreatorTimelineCanvas
import com.deadshot.ai.core.media.CreatorTimelineClip
import com.deadshot.ai.core.media.CreatorTimelineProject
import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.media.CreatorTimelineTrack
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

class CreatorSoundDesignerSkillTest {
    private class TestProtector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.reversedArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.reversedArray()
    }

    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun mixesVerifiedNarrationManifestIntoPrivateStereoMaster() = runBlocking {
        val projectId = "sound-test01"
        val projectsRoot = File(temporary.root, "creator-projects").also { assertTrue(it.mkdirs()) }
        val runDirectory = File(projectsRoot, "$projectId/generated/narration/run-1")
        assertTrue(runDirectory.mkdirs())
        val wave = File(runDirectory, "narration-001.wav")
        writeWave(wave, ShortArray(8_000) { 4_000 })
        val manifest = JSONObject()
            .put("schema_version", 2)
            .put("status", "generated")
            .put("project_id", projectId)
            .put("channel_id", "the_cosmic_lens")
            .put("narrator_profile_id", "the_cosmic_lens_primary_narrator_v1")
            .put("voice_lock_policy", "persist exact offline voice and engine per channel; block silent substitution")
            .put("language_tag", "en-US")
            .put("voice_name", "Offline primary test voice")
            .put("network_required", false)
            .put("files", JSONArray().put(
                JSONObject()
                    .put("index", 1)
                    .put("path", wave.name)
                    .put("characters", 24)
                    .put("size_bytes", wave.length())
                    .put("sha256", sha256(wave))
            ))
        File(runDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)

        val profile = ProfessionalSkillCatalog.runtimeProfiles().single { it.id == "sound_designer" }
        val skill = CreatorSoundDesignerSkill(profile, projectsRoot)
        val result = skill.execute(
            BrainTask(
                id = "sound-design-1",
                instruction = "WORKFLOW: $projectId\nCURRENT STEP: sound_design",
                skillId = "sound_designer"
            )
        ).getOrThrow()

        val output = File(projectsRoot, "$projectId/generated/audio/narration-master.wav")
        assertTrue(output.isFile)
        assertTrue(output.length() > 44L)
        assertTrue(result.contains("[REAL LOCAL PCM SOUND MIX GENERATED]"))
        assertTrue(result.contains("Music / ambience / SFX: not attached"))
        assertTrue(result.contains("Peak-mastered output:"))
        assertTrue(result.contains("clipped samples: 0"))
        assertTrue(result.contains("SHA-256:"))
    }


    @Test
    fun mixesTimelineLicensedMusicStemWithNarrationUsingOwnerGainAndFades() = runBlocking {
        val projectId = "sound-stem01"
        val projectsRoot = File(temporary.root, "creator-projects").also { assertTrue(it.mkdirs()) }
        val runDirectory = File(projectsRoot, "$projectId/generated/narration/run-1")
        assertTrue(runDirectory.mkdirs())
        val narration = File(runDirectory, "narration-001.wav")
        writeWave(narration, ShortArray(8_000) { 3_000 })
        writeManifest(projectId, runDirectory, narration)

        val sourceMusic = File(temporary.root, "licensed-music.wav")
        writeWave(sourceMusic, ShortArray(8_000) { 1_000 })
        val library = CreatorTrustedAssetLibrary(File(projectsRoot, "$projectId/assets"))
        val record = library.importAsset(
            source = sourceMusic,
            id = "licensed-music",
            sourceReference = "public-domain:test-fixture",
            rights = CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE,
            licenseEvidence = "Test fixture: public-domain source record"
        )
        val timelineStore = newTimelineStore(projectId, record)
        val profile = ProfessionalSkillCatalog.runtimeProfiles().single { it.id == "sound_designer" }
        val skill = CreatorSoundDesignerSkill(profile, projectsRoot, timelineStore = timelineStore)
        val result = skill.execute(
            BrainTask(
                id = "sound-design-licensed-1",
                instruction = "WORKFLOW: $projectId\nCURRENT STEP: sound_design",
                skillId = "sound_designer"
            )
        ).getOrThrow()

        val output = File(projectsRoot, "$projectId/generated/audio/soundtrack-master.wav")
        assertTrue(output.isFile)
        assertTrue(output.length() > 44L)
        assertTrue(result.contains("Licensed timeline audio stems mixed: 1"))
        assertTrue(result.contains("Music stems: 1"))
        assertTrue(result.contains("public-domain:test-fixture"))
        assertTrue(result.contains("Role defaults: music 0.22"))
        assertTrue(result.contains("clipped samples: 0"))
    }

    @Test
    fun refusesTimelineAudioWithoutCommercialRightsEvidence() = runBlocking {
        val projectId = "sound-rights01"
        val projectsRoot = File(temporary.root, "creator-projects").also { assertTrue(it.mkdirs()) }
        val runDirectory = File(projectsRoot, "$projectId/generated/narration/run-1")
        assertTrue(runDirectory.mkdirs())
        val narration = File(runDirectory, "narration-001.wav")
        writeWave(narration, ShortArray(8_000) { 2_000 })
        writeManifest(projectId, runDirectory, narration)

        val sourceMusic = File(temporary.root, "unlicensed-music.wav")
        writeWave(sourceMusic, ShortArray(8_000) { 800 })
        val library = CreatorTrustedAssetLibrary(File(projectsRoot, "$projectId/assets"))
        val record = library.importAsset(
            source = sourceMusic,
            id = "unreviewed-music",
            sourceReference = "external:unknown-source",
            rights = CreatorAssetRights.UNREVIEWED
        )
        val timelineStore = newTimelineStore(projectId, record)
        val profile = ProfessionalSkillCatalog.runtimeProfiles().single { it.id == "sound_designer" }
        val skill = CreatorSoundDesignerSkill(profile, projectsRoot, timelineStore = timelineStore)
        val result = skill.execute(
            BrainTask(
                id = "sound-design-unlicensed-1",
                instruction = "WORKFLOW: $projectId\nCURRENT STEP: sound_design",
                skillId = "sound_designer"
            )
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("not cleared for commercial use"))
        assertTrue(!File(projectsRoot, "$projectId/generated/audio/soundtrack-master.wav").exists())
    }

    private fun writeManifest(projectId: String, runDirectory: File, wave: File) {
        val manifest = JSONObject()
            .put("schema_version", 2)
            .put("status", "generated")
            .put("project_id", projectId)
            .put("channel_id", "the_cosmic_lens")
            .put("narrator_profile_id", "the_cosmic_lens_primary_narrator_v1")
            .put("voice_lock_policy", "persist exact offline voice and engine per channel; block silent substitution")
            .put("language_tag", "en-US")
            .put("voice_name", "Offline primary test voice")
            .put("network_required", false)
            .put("files", JSONArray().put(
                JSONObject().put("index", 1).put("path", wave.name)
                    .put("characters", 24).put("size_bytes", wave.length()).put("sha256", sha256(wave))
            ))
        File(runDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
    }

    private fun newTimelineStore(
        projectId: String,
        record: com.deadshot.ai.core.media.CreatorTrustedAssetRecord
    ): CreatorTimelineProjectStore {
        val timelineStore = CreatorTimelineProjectStore(
            File(temporary.root, "creator-media-$projectId"),
            TestProtector()
        )
        timelineStore.save(
            CreatorTimelineProject(
                id = projectId,
                title = "Sound stem test",
                canvas = CreatorTimelineCanvas(1920, 1080, frameRateNumerator = 30, frameRateDenominator = 1),
                durationFrames = 30,
                primaryNarratorId = "the_cosmic_lens_primary_narrator_v1",
                narrationBeats = emptyList(),
                assets = listOf(CreatorTimelineAsset(record.id, record.sha256, record.sourceReference)),
                clips = listOf(CreatorTimelineClip(
                    id = "music-bed",
                    track = CreatorTimelineTrack.MUSIC,
                    startFrame = 0,
                    durationFrames = 30,
                    assetIds = listOf(record.id),
                    audioGain = 1.0f,
                    audioFadeInFrames = 5,
                    audioFadeOutFrames = 5
                ))
            )
        )
        return timelineStore
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    private fun writeWave(file: File, samples: ShortArray) {
        RandomAccessFile(file, "rw").use { out ->
            out.writeBytes("RIFF")
            out.writeIntLE(36 + samples.size * 2)
            out.writeBytes("WAVEfmt ")
            out.writeIntLE(16)
            out.writeShortLE(1)
            out.writeShortLE(1)
            out.writeIntLE(8_000)
            out.writeIntLE(16_000)
            out.writeShortLE(2)
            out.writeShortLE(16)
            out.writeBytes("data")
            out.writeIntLE(samples.size * 2)
            samples.forEach { out.writeShortLE(it.toInt()) }
        }
    }

    private fun RandomAccessFile.writeIntLE(value: Int) {
        write(value and 0xff)
        write((value ushr 8) and 0xff)
        write((value ushr 16) and 0xff)
        write((value ushr 24) and 0xff)
    }

    private fun RandomAccessFile.writeShortLE(value: Int) {
        write(value and 0xff)
        write((value ushr 8) and 0xff)
    }
}
