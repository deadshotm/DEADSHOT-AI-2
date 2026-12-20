package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.skills.CreatorSoundDesignerSkill
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.media.CreatorSoundtrackTrackStore
import com.deadshot.ai.core.media.CreatorSoundtrackAssignment
import com.deadshot.ai.core.media.CreatorSoundtrackRole
import com.deadshot.ai.core.media.CreatorTrustedAssetLibrary
import com.deadshot.ai.core.media.CreatorAssetRights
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
    fun mixesClearedHashVerifiedMusicIntoTheSameProjectSoundtrack() = runBlocking {
        val projectId = "sound-track01"
        val projectsRoot = File(temporary.root, "soundtrack-projects").also { assertTrue(it.mkdirs()) }
        val narrationDirectory = File(projectsRoot, "$projectId/generated/narration/run-1")
        assertTrue(narrationDirectory.mkdirs())
        val narration = File(narrationDirectory, "narration-001.wav")
        writeWave(narration, ShortArray(8_000) { 2_000 })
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
                JSONObject().put("index", 1).put("path", narration.name).put("characters", 24)
                    .put("size_bytes", narration.length()).put("sha256", sha256(narration))
            ))
        File(narrationDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)

        val assetLibrary = CreatorTrustedAssetLibrary(File(projectsRoot, "$projectId/assets"))
        val musicSource = File(temporary.root, "licensed-music.wav")
        writeWave(musicSource, ShortArray(8_000) { 1_000 })
        val musicAsset = assetLibrary.importAsset(
            source = musicSource,
            id = "music-track-1",
            sourceReference = "Owner-selected licensed music test source"
        )
        assetLibrary.setRights(
            musicAsset.id,
            CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE,
            "Owner verified commercial-use license for test asset"
        )
        val protector = object : CreatorProjectDataProtector {
            override fun encrypt(plaintext: ByteArray): ByteArray =
                byteArrayOf(0x53, 0x54, 0x01) + plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
            override fun decrypt(ciphertext: ByteArray): ByteArray {
                require(ciphertext.size >= 3 && ciphertext[0] == 0x53.toByte() &&
                    ciphertext[1] == 0x54.toByte() && ciphertext[2] == 0x01.toByte())
                return ciphertext.drop(3).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
            }
        }
        val trackStore = CreatorSoundtrackTrackStore(projectsRoot, protector)
        trackStore.save(projectId, listOf(CreatorSoundtrackAssignment(
            assetId = musicAsset.id,
            role = CreatorSoundtrackRole.MUSIC,
            startMillis = 0L,
            gain = 0.8f
        )))

        val profile = ProfessionalSkillCatalog.runtimeProfiles().single { it.id == "sound_designer" }
        val skill = CreatorSoundDesignerSkill(profile, projectsRoot, soundtrackTrackStore = trackStore)
        val result = skill.execute(
            BrainTask(
                id = "sound-design-layered",
                instruction = "WORKFLOW: $projectId\nCURRENT STEP: sound_design",
                skillId = "sound_designer"
            )
        ).getOrThrow()

        val output = File(projectsRoot, "$projectId/generated/audio/soundtrack-master.wav")
        assertTrue(output.isFile && output.length() > 44L)
        assertTrue(result.contains("MUSIC=1"))
        assertTrue(result.contains("all files hash-verified and rights-cleared"))
        assertTrue(result.contains("clipped samples: 0"))
    }

    @Test
    fun soundDesignerFailsClosedWhenAssignedStemHasNoCommercialRightsEvidence() = runBlocking {
        val projectId = "sound-rights01"
        val projectsRoot = File(temporary.root, "sound-rights-projects").also { assertTrue(it.mkdirs()) }
        val narrationDirectory = File(projectsRoot, "$projectId/generated/narration/run-1")
        assertTrue(narrationDirectory.mkdirs())
        val narration = File(narrationDirectory, "narration-001.wav")
        writeWave(narration, ShortArray(8_000) { 2_000 })
        val manifest = JSONObject()
            .put("schema_version", 2).put("status", "generated").put("project_id", projectId)
            .put("channel_id", "the_cosmic_lens").put("narrator_profile_id", "the_cosmic_lens_primary_narrator_v1")
            .put("voice_lock_policy", "persist exact offline voice and engine per channel; block silent substitution")
            .put("language_tag", "en-US").put("voice_name", "Offline primary test voice").put("network_required", false)
            .put("files", JSONArray().put(JSONObject().put("index", 1).put("path", narration.name)
                .put("characters", 24).put("size_bytes", narration.length()).put("sha256", sha256(narration))))
        File(narrationDirectory, "narration-manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
        val assetLibrary = CreatorTrustedAssetLibrary(File(projectsRoot, "$projectId/assets"))
        val musicSource = File(temporary.root, "unreviewed-music.wav")
        writeWave(musicSource, ShortArray(8_000) { 1_000 })
        val asset = assetLibrary.importAsset(musicSource, "music-unreviewed", "Owner-selected but unreviewed source")
        val store = CreatorSoundtrackTrackStore(projectsRoot, object : CreatorProjectDataProtector {
            override fun encrypt(plaintext: ByteArray): ByteArray = byteArrayOf(1) + plaintext
            override fun decrypt(ciphertext: ByteArray): ByteArray { require(ciphertext.first() == 1.toByte()); return ciphertext.drop(1).toByteArray() }
        })
        store.save(projectId, listOf(CreatorSoundtrackAssignment(asset.id, CreatorSoundtrackRole.MUSIC)))
        val skill = CreatorSoundDesignerSkill(
            ProfessionalSkillCatalog.runtimeProfiles().single { it.id == "sound_designer" },
            projectsRoot, soundtrackTrackStore = store
        )
        val result = skill.execute(BrainTask("rights-check", "WORKFLOW: $projectId", "sound_designer"))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("license evidence") == true)
        assertTrue(!File(projectsRoot, "$projectId/generated/audio/soundtrack-master.wav").exists())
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
