package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorPreviewArtifact
import com.deadshot.ai.core.media.CreatorPreviewArtifactStore
import com.deadshot.ai.core.media.CreatorVideoFacts
import com.deadshot.ai.core.media.CreatorVideoMediaProbe
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class CreatorPreviewArtifactStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun previewArtifactIsEncryptedTimelineBoundAndHashVerified() {
        val root = temporary.newFolder("projects")
        val previewDirectory = File(root, "preview-approvals/preview-test/previews")
        assertTrue(previewDirectory.mkdirs())
        val preview = File(previewDirectory, "review-preview.mp4")
        preview.writeBytes(ByteArray(2_048) { (it % 251).toByte() })
        val timelineHash = "a".repeat(64)
        val facts = CreatorVideoFacts(960, 540, 10_000, "video/avc", "audio/mp4a-latm", 48_000, 2, 30)
        val probe = CreatorVideoMediaProbe { facts }
        val store = CreatorPreviewArtifactStore(root, TestProtector(), probe)
        val artifact = CreatorPreviewArtifact(
            projectId = "preview-test",
            timelineSha256 = timelineHash,
            file = preview,
            sha256 = sha256(preview),
            width = 960,
            height = 540,
            durationMillis = 10_000,
            createdAtEpochMs = 1_800_000_000_000L,
            warnings = listOf("A claim still needs source verification.")
        )

        store.save(artifact)
        val restored = store.load("preview-test", timelineHash)

        assertNotNull(restored)
        assertEquals(artifact.sha256, restored!!.sha256)
        assertEquals(artifact.timelineSha256, restored.timelineSha256)
        assertEquals(listOf("A claim still needs source verification."), restored.warnings)
        assertNull(store.load("preview-test", "b".repeat(64)))

        preview.appendBytes(byteArrayOf(1))
        assertTrue(runCatching { store.load("preview-test", timelineHash) }.isFailure)
    }

    private class TestProtector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = encrypt(ciphertext)
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
}
