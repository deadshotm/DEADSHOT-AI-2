package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorSoundtrackAssignment
import com.deadshot.ai.core.media.CreatorSoundtrackRole
import com.deadshot.ai.core.media.CreatorSoundtrackTrackStore
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CreatorSoundtrackTrackStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private class TestProtector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            byteArrayOf(0x53, 0x54, 0x01) + plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            require(ciphertext.size >= 3 && ciphertext[0] == 0x53.toByte() &&
                ciphertext[1] == 0x54.toByte() && ciphertext[2] == 0x01.toByte()) {
                "Invalid test ciphertext."
            }
            return ciphertext.drop(3).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        }
    }

    @Test
    fun savesAndRestoresMixAssignmentsWithoutStoringPlaintextPaths() {
        val root = temporary.newFolder("projects")
        val store = CreatorSoundtrackTrackStore(root, TestProtector())
        val assignments = listOf(
            CreatorSoundtrackAssignment(
                assetId = "asset-music",
                role = CreatorSoundtrackRole.MUSIC,
                startMillis = 1_500L,
                gain = 0.28f,
                fadeInMillis = 2_000L,
                fadeOutMillis = 3_000L
            ),
            CreatorSoundtrackAssignment(
                assetId = "asset-sfx",
                role = CreatorSoundtrackRole.SOUND_EFFECT,
                startMillis = 12_000L,
                gain = 0.9f
            )
        )

        store.save("venus-doc", assignments)

        assertEquals(assignments, store.load("venus-doc"))
        val file = root.resolve("soundtrack-tracks/venus-doc/tracks.dsst")
        assertTrue(file.isFile)
        val stored = String(file.readBytes(), Charsets.UTF_8)
        assertFalse(stored.contains("asset-music"))
        assertFalse(stored.contains("MUSIC"))
    }

    @Test
    fun emptyAssignmentsDeleteThePersistedMix() {
        val store = CreatorSoundtrackTrackStore(temporary.newFolder("projects"), TestProtector())
        store.save("venus-doc", listOf(CreatorSoundtrackAssignment("music-1", CreatorSoundtrackRole.MUSIC)))
        store.save("venus-doc", emptyList())
        assertTrue(store.load("venus-doc").isEmpty())
        assertFalse(store.delete("venus-doc"))
    }

    @Test
    fun rejectsDuplicateAssetIdsAndOutOfRangeMixParameters() {
        val store = CreatorSoundtrackTrackStore(temporary.newFolder("projects"), TestProtector())
        val duplicate = listOf(
            CreatorSoundtrackAssignment("music-1", CreatorSoundtrackRole.MUSIC),
            CreatorSoundtrackAssignment("music-1", CreatorSoundtrackRole.AMBIENCE)
        )
        assertTrue(runCatching { store.save("venus-doc", duplicate) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            store.save("venus-doc", listOf(CreatorSoundtrackAssignment(
                "music-2", CreatorSoundtrackRole.MUSIC, gain = Float.NaN
            )))
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            store.save("venus-doc", listOf(CreatorSoundtrackAssignment(
                "../outside", CreatorSoundtrackRole.MUSIC
            )))
        }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun soundtrackRolesMapToTheExpectedMixerChannels() {
        assertEquals(com.deadshot.ai.core.media.CreatorAudioRole.MUSIC, CreatorSoundtrackRole.MUSIC.toAudioRole())
        assertEquals(com.deadshot.ai.core.media.CreatorAudioRole.AMBIENCE, CreatorSoundtrackRole.AMBIENCE.toAudioRole())
        assertEquals(com.deadshot.ai.core.media.CreatorAudioRole.SOUND_EFFECT, CreatorSoundtrackRole.SOUND_EFFECT.toAudioRole())
    }

    @Test
    fun rejectsUnsafeProjectIdsAndCorruptedEncryptedRecords() {
        val root = temporary.newFolder("projects")
        val store = CreatorSoundtrackTrackStore(root, TestProtector())
        assertTrue(runCatching { store.load("../outside") }.exceptionOrNull() is IllegalArgumentException)

        store.save("venus-doc", listOf(CreatorSoundtrackAssignment("music-1", CreatorSoundtrackRole.MUSIC)))
        val file = root.resolve("soundtrack-tracks/venus-doc/tracks.dsst")
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(runCatching { store.load("venus-doc") }.isFailure)
    }
}
