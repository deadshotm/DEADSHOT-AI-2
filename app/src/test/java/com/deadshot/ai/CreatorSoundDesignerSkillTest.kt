package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.skills.CreatorSoundDesignerSkill
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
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
