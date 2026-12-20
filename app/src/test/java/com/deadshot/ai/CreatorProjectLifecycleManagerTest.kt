package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorTimelineProjectStore
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import com.deadshot.ai.core.workflow.CreatorProjectHistoryStore
import com.deadshot.ai.core.workflow.CreatorProjectLifecycleManager
import com.deadshot.ai.core.workflow.CreatorProjectRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CreatorProjectLifecycleManagerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun permanentDeletePurgesTextTimelineEvidenceAssetsPreviewAndFinalMedia() {
        val files = temporary.newFolder("app-files")
        val protector = TestProtector()
        val history = CreatorProjectHistoryStore(File(files, "creator-history"), protector)
        val timeline = CreatorTimelineProjectStore(File(files, "creator-media"), protector)
        val projectId = "deadshot01"
        history.save(
            CreatorProjectRecord(
                id = projectId,
                title = "Test documentary",
                format = "YouTube Documentary",
                topic = "Venus",
                status = "IN_PROGRESS",
                content = "Test project content"
            )
        )

        File(files, "creator-projects/$projectId/assets").apply {
            assertTrue(mkdirs())
            File(this, "source.mp4").writeBytes(ByteArray(2_048))
        }
        File(files, "creator-projects/$projectId/render").apply {
            assertTrue(mkdirs())
            File(this, "final-documentary.mp4").writeBytes(ByteArray(4_096))
        }
        File(files, "creator-projects/preview-approvals/$projectId/previews").apply {
            assertTrue(mkdirs())
            File(this, "review-preview.mp4").writeBytes(ByteArray(2_048))
        }
        File(files, "creator-media/creator-timelines/$projectId").apply {
            assertTrue(mkdirs())
            File(this, "current.dscp").writeBytes(ByteArray(128))
        }

        val lifecycle = CreatorProjectLifecycleManager(files, history, timeline)
        assertTrue(lifecycle.permanentlyDelete(projectId))
        assertNull(history.get(projectId))
        assertFalse(File(files, "creator-projects/$projectId").exists())
        assertFalse(File(files, "creator-projects/preview-approvals/$projectId").exists())
        assertFalse(File(files, "creator-media/creator-timelines/$projectId").exists())
    }

    @Test
    fun missingHistoryRecordDoesNotDeleteUnrelatedOrOrphanedStorage() {
        val files = temporary.newFolder("app-files")
        val protector = TestProtector()
        val history = CreatorProjectHistoryStore(File(files, "creator-history"), protector)
        val timeline = CreatorTimelineProjectStore(File(files, "creator-media"), protector)
        val projectId = "orphan01"
        val assetDirectory = File(files, "creator-projects/$projectId/assets").apply { assertTrue(mkdirs()) }
        File(assetDirectory, "keep.mp4").writeBytes(ByteArray(2_048))

        val lifecycle = CreatorProjectLifecycleManager(files, history, timeline)
        assertFalse(lifecycle.permanentlyDelete(projectId))
        assertTrue(File(assetDirectory, "keep.mp4").isFile)
    }

    private class TestProtector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray = encrypt(ciphertext)
    }
}
