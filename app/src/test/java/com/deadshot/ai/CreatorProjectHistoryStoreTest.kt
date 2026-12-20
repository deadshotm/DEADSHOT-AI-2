package com.deadshot.ai

import com.deadshot.ai.core.workflow.CreatorProjectHistoryStore
import com.deadshot.ai.core.workflow.AesGcmCreatorProjectDataProtector
import com.deadshot.ai.core.workflow.CreatorProjectRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import javax.crypto.spec.SecretKeySpec

class CreatorProjectHistoryStoreTest {
    private fun withStore(block: (CreatorProjectHistoryStore) -> Unit) {
        val root = Files.createTempDirectory("deadshot-project-history").toFile()
        val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        try {
            block(CreatorProjectHistoryStore(root, protector))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun project(
        id: String = "creator-project01",
        content: String = "First script draft",
        status: String = "RUNNING"
    ) = CreatorProjectRecord(
        id = id,
        title = "YouTube Documentary · Venus",
        format = "YouTube Documentary",
        topic = "Venus",
        status = status,
        content = content
    )

    @Test
    fun saveUpdateAndVersionHistoryArePersistent() = withStore { store ->
        store.save(project())
        store.save(project(content = "Revised script", status = "COMPLETED"))

        val current = store.get("creator-project01")
        assertNotNull(current)
        assertEquals("Revised script", current?.content)
        assertEquals("COMPLETED", current?.status)
        assertEquals(1, store.versionHistory("creator-project01").size)
        assertEquals("First script draft", store.versionHistory("creator-project01").first().snapshot.content)
    }

    @Test
    fun archiveRestoreAndSoftDeleteAreRecoverable() = withStore { store ->
        store.save(project())
        assertTrue(store.archive("creator-project01"))
        assertTrue(store.list().isEmpty())
        assertEquals(1, store.list(includeArchived = true).size)

        assertTrue(store.restore("creator-project01"))
        assertEquals(1, store.list().size)

        assertTrue(store.delete("creator-project01"))
        assertTrue(store.list().isEmpty())
        assertEquals(1, store.list(includeDeleted = true).size)
        assertTrue(store.restore("creator-project01"))
        assertEquals(1, store.list().size)
    }

    @Test
    fun restoreVersionCreatesNewSnapshotAndRestoresPriorContent() = withStore { store ->
        store.save(project())
        store.save(project(content = "Second draft"))
        val firstVersion = store.versionHistory("creator-project01").single()

        assertTrue(store.restoreVersion("creator-project01", firstVersion.id))
        assertEquals("First script draft", store.get("creator-project01")?.content)
        assertEquals(2, store.versionHistory("creator-project01").size)
    }

    @Test
    fun permanentDeleteRemovesProjectAndVersions() = withStore { store ->
        store.save(project())
        store.save(project(content = "Second draft"))
        assertTrue(store.permanentlyDelete("creator-project01"))
        assertNull(store.get("creator-project01"))
        assertTrue(store.versionHistory("creator-project01").isEmpty())
        assertFalse(store.permanentlyDelete("creator-project01"))
    }


    @Test
    fun savedProjectAndVersionFilesDoNotExposePlaintext() {
        val root = Files.createTempDirectory("deadshot-encrypted-project").toFile()
        val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        try {
            val store = CreatorProjectHistoryStore(root, protector)
            store.save(project(content = "SENSITIVE PRIVATE SCRIPT TEXT"))
            store.save(project(content = "Revised private script"))
            val allStored = root.walkTopDown()
                .filter { it.isFile }
                .joinToString("") { it.readBytes().toString(Charsets.ISO_8859_1) }

            assertFalse(allStored.contains("SENSITIVE PRIVATE SCRIPT TEXT"))
            assertFalse(allStored.contains("Revised private script"))
            assertEquals("Revised private script", store.get("creator-project01")?.content)
            assertEquals("SENSITIVE PRIVATE SCRIPT TEXT", store.versionHistory("creator-project01").single().snapshot.content)
        } finally {
            root.deleteRecursively()
        }
    }



    @Test
    fun aesGcmUsesFreshIvForRepeatedPlaintext() {
        val key = SecretKeySpec(ByteArray(32) { (it + 11).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        val first = protector.encrypt("same script".toByteArray(Charsets.UTF_8))
        val second = protector.encrypt("same script".toByteArray(Charsets.UTF_8))

        assertFalse(first.contentEquals(second))
        assertEquals("same script", String(protector.decrypt(first), Charsets.UTF_8))
        assertEquals("same script", String(protector.decrypt(second), Charsets.UTF_8))
    }

    @Test(expected = javax.crypto.AEADBadTagException::class)
    fun aesGcmDetectsCiphertextTampering() {
        val key = SecretKeySpec(ByteArray(32) { (it + 13).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        val ciphertext = protector.encrypt("integrity protected".toByteArray(Charsets.UTF_8))
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 0x01).toByte()
        protector.decrypt(ciphertext)
    }

    @Test
    fun encryptedProjectPersistsStructuredWorkflowCheckpointAcrossReopen() {
        val root = Files.createTempDirectory("deadshot-project-checkpoint").toFile()
        val key = SecretKeySpec(ByteArray(32) { (it + 21).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        val encodedState = """{"schema_version":1,"plan":{"workflow_id":"creator-project01","title":"Demo","steps":[]},"completed_steps":[]}"""
        try {
            val store = CreatorProjectHistoryStore(root, protector)
            val original = project().copy(workflowStateJson = encodedState)
            store.save(original)
            store.save(original.copy(workflowStateJson = encodedState.replace("Demo", "Demo updated")))

            val reopened = CreatorProjectHistoryStore(root, protector)
            assertEquals(encodedState.replace("Demo", "Demo updated"), reopened.get("creator-project01")?.workflowStateJson)
            val previous = reopened.versionHistory("creator-project01").first()
            assertEquals(encodedState, previous.snapshot.workflowStateJson)
            assertTrue(reopened.restoreVersion("creator-project01", previous.id))
            assertEquals(encodedState, reopened.get("creator-project01")?.workflowStateJson)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun encryptedProjectsCanBeReopenedWithSameKey() {
        val root = Files.createTempDirectory("deadshot-project-reopen").toFile()
        val key = SecretKeySpec(ByteArray(32) { (it + 9).toByte() }, "AES")
        val protector = AesGcmCreatorProjectDataProtector { key }
        try {
            CreatorProjectHistoryStore(root, protector).save(project(content = "Persist between app sessions"))
            val reopened = CreatorProjectHistoryStore(root, protector)
            assertEquals("Persist between app sessions", reopened.get("creator-project01")?.content)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun wrongEncryptionKeyCannotReadProjectData() {
        val root = Files.createTempDirectory("deadshot-wrong-project-key").toFile()
        val first = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val second = SecretKeySpec(ByteArray(32) { (it + 2).toByte() }, "AES")
        try {
            CreatorProjectHistoryStore(root, AesGcmCreatorProjectDataProtector { first }).save(project())
            val wrongKeyStore = CreatorProjectHistoryStore(root, AesGcmCreatorProjectDataProtector { second })
            assertTrue(wrongKeyStore.get("creator-project01") == null)
        } finally {
            root.deleteRecursively()
        }
    }


    @Test
    fun atomicSavePreservesAnUnrelatedPredictableTempFile() {
        val root = Files.createTempDirectory("deadshot-history-temp-collision").toFile()
        val projects = File(root, "projects").apply { mkdirs() }
        val ownerTemp = File(projects, "creator-project01.json.tmp").apply {
            writeText("owner-owned temporary data", Charsets.UTF_8)
        }
        try {
            val key = SecretKeySpec(ByteArray(32) { (it + 3).toByte() }, "AES")
            val store = CreatorProjectHistoryStore(root, AesGcmCreatorProjectDataProtector { key })
            store.save(project())
            assertEquals("owner-owned temporary data", ownerTemp.readText(Charsets.UTF_8))
            assertEquals("First script draft", store.get("creator-project01")?.content)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unreadableExistingProjectIsNotOverwrittenByAnotherEncryptionKey() {
        val root = Files.createTempDirectory("deadshot-history-preserve-unreadable").toFile()
        val originalKey = SecretKeySpec(ByteArray(32) { (it + 4).toByte() }, "AES")
        val wrongKey = SecretKeySpec(ByteArray(32) { (it + 5).toByte() }, "AES")
        try {
            CreatorProjectHistoryStore(root, AesGcmCreatorProjectDataProtector { originalKey }).save(project())
            val projectFile = File(root, "projects/creator-project01.json")
            val before = projectFile.readBytes()

            val wrongKeyStore = CreatorProjectHistoryStore(root, AesGcmCreatorProjectDataProtector { wrongKey })
            try {
                wrongKeyStore.save(project(content = "replacement data"))
                throw AssertionError("An unreadable existing project must not be overwritten.")
            } catch (_: java.io.IOException) {
                // Expected: fail closed and preserve the original encrypted bytes.
            }

            assertTrue(before.contentEquals(projectFile.readBytes()))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun traversalLikeProjectIdsAreRejected() = withStore { store ->
        store.get("../unsafe")
    }
}
