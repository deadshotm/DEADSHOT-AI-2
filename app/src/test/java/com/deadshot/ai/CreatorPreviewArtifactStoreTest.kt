package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorPreviewArtifact
import com.deadshot.ai.core.media.CreatorPreviewArtifactStore
import com.deadshot.ai.core.media.CreatorIndependentMediaQaReceipt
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

    @Test
    fun invalidatingPreviewPreventsStaleAudioMixPreviewFromBeingReloaded() {
        val root = temporary.newFolder("invalidate-projects")
        val manifest = File(root, "preview-approvals/invalidate01/previews/preview-manifest.dscp")
        assertTrue(manifest.parentFile!!.mkdirs())
        manifest.writeBytes(byteArrayOf(1, 2, 3))
        val store = CreatorPreviewArtifactStore(root, TestProtector(), CreatorVideoMediaProbe {
            CreatorVideoFacts(960, 540, 1_000, "video/avc", "audio/mp4a-latm", 48_000, 2, 30)
        })

        assertTrue(store.invalidatePreview("invalidate01"))
        assertNull(store.load("invalidate01", "a".repeat(64)))
        assertTrue(manifest.parentFile!!.isDirectory)
        assertTrue(runCatching { store.invalidatePreview("../outside") }.isFailure)
    }

    @Test
    fun finalExportReceiptIsEncryptedHashBoundAndListedForHistory() {
        val root = temporary.newFolder("final-projects")
        val projectId = "final-test01"
        val renderDirectory = File(root, "$projectId/render")
        assertTrue(renderDirectory.mkdirs())
        val finalFile = File(renderDirectory, "final-documentary.mp4")
        finalFile.writeBytes(ByteArray(4_096) { (it % 239).toByte() })
        val timelineHash = "c".repeat(64)
        val previewHash = "d".repeat(64)
        val facts = CreatorVideoFacts(1_920, 1_080, 60_000, "video/avc", "audio/mp4a-latm", 48_000, 2, 30)
        val store = CreatorPreviewArtifactStore(root, TestProtector(), CreatorVideoMediaProbe { facts })
        val qa = CreatorIndependentMediaQaReceipt(
            file = finalFile,
            sha256 = sha256(finalFile),
            passed = true,
            checks = listOf("H.264 confirmed", "AAC confirmed", "2K dimensions confirmed"),
            issues = emptyList()
        )

        val saved = store.saveFinal(projectId, timelineHash, previewHash, qa)
        val loaded = store.loadFinal(projectId, timelineHash, previewHash)
        assertNotNull(loaded)
        assertEquals(saved.sha256, loaded!!.sha256)
        assertEquals(finalFile.canonicalFile, loaded.file)
        assertEquals(3, loaded.qaChecks.size)
        assertEquals(1, store.listFinalExports(projectId).size)
        assertNull(store.loadFinal(projectId, timelineHash, "e".repeat(64)))
        assertTrue(runCatching {
            store.saveFinal(
                projectId,
                timelineHash,
                previewHash,
                qa.copy(passed = false)
            )
        }.isFailure)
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
