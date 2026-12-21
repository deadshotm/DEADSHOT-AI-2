package com.deadshot.ai

import com.deadshot.ai.core.workflow.*
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CreatorYouTubeResumableUploadEngineTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Protector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray) = plaintext.reversedArray()
        override fun decrypt(ciphertext: ByteArray) = ciphertext.reversedArray()
    }

    private class FakeTransport : CreatorYouTubeResumableUploadTransport {
        var serverOffset = 0L
        var sessionCreations = 0
        var shouldLoseFirstAcknowledgement = true
        val attemptedOffsets = mutableListOf<Long>()
        private val url = "https://www.googleapis.com/upload/youtube/v3/videos?upload_id=test-session-001"

        override suspend fun createSession(metadata: CreatorYouTubeMetadata, totalBytes: Long): String {
            sessionCreations += 1
            return url
        }

        override suspend fun querySession(
            sessionUrl: String,
            totalBytes: Long
        ): CreatorYouTubeUploadServerState {
            assertEquals(url, sessionUrl)
            return CreatorYouTubeUploadServerState.Incomplete(serverOffset)
        }

        override suspend fun uploadChunk(
            sessionUrl: String,
            file: File,
            startOffset: Long,
            chunkBytes: Int,
            totalBytes: Long
        ): CreatorYouTubeUploadServerState {
            assertEquals(serverOffset, startOffset)
            attemptedOffsets += startOffset
            serverOffset = startOffset + chunkBytes
            if (shouldLoseFirstAcknowledgement) {
                shouldLoseFirstAcknowledgement = false
                // Simulate YouTube accepting the bytes while the response is lost to the client.
                throw IOException("Connection dropped after server acknowledgement.")
            }
            return if (serverOffset == totalBytes) {
                CreatorYouTubeUploadServerState.Complete("youtube-video-resumed-001")
            } else {
                CreatorYouTubeUploadServerState.Incomplete(serverOffset)
            }
        }
    }

    private fun metadata() = CreatorYouTubeMetadata(
        title = "Venus: Earth's Evil Twin",
        description = "Reviewed science documentary.",
        hashtags = listOf("#Venus"),
        tags = listOf("Venus"),
        chapters = listOf(CreatorYouTubeChapter(0, "Opening")),
        keyPoints = listOf("Venus has a dense atmosphere."),
        categoryId = "27",
        language = "en",
        madeForKids = false,
        thumbnailPath = null
    )

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    private fun createApprovedJob(root: File, file: File): CreatorYouTubePublishJob {
        val meta = metadata()
        val store = CreatorYouTubePublishJobStore(root, Protector())
        val draft = CreatorYouTubePublishJob(
            id = "creator-upload-001",
            projectId = "venus-project",
            videoPath = file.canonicalPath,
            videoSha256 = sha256(file),
            metadata = meta,
            metadataSha256 = meta.sha256(),
            visibility = CreatorYouTubeVisibility.PRIVATE
        )
        store.saveDraft(draft)
        val now = System.currentTimeMillis()
        store.approve(
            draft.id,
            CreatorYouTubePublishApproval(
                draft.videoSha256, draft.metadataSha256, CreatorYouTubeVisibility.PRIVATE, now, true
            )
        )
        return store.get(draft.id)!!
    }

    @Test
    fun resumesAfterProcessRestartUsingServerAcknowledgedOffset() {
        val root = temporary.newFolder("journal")
        val media = temporary.newFile("documentary.mp4").apply {
            writeBytes(ByteArray(700 * 1024) { (it % 251).toByte() })
        }
        val approved = createApprovedJob(root, media)
        val transport = FakeTransport()
        val firstStore = CreatorYouTubePublishJobStore(root, Protector())
        val firstEngine = CreatorYouTubeResumableUploadEngine(transport, firstStore, 256 * 1024)

        try {
            kotlinx.coroutines.runBlocking { firstEngine.upload(approved.id, media) }
            fail("The simulated network interruption should be visible to the caller.")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("Connection dropped"))
        }

        val interrupted = firstStore.get(approved.id)!!
        assertEquals(CreatorYouTubeJobState.UPLOAD_PENDING, interrupted.state)
        assertNotNull(interrupted.uploadSessionUrl)
        assertEquals(0L, interrupted.uploadedBytes)
        assertEquals(700L * 1024L, interrupted.uploadTotalBytes)

        // Construct a fresh journal and coordinator as if Android had killed and restarted the app.
        val restartedStore = CreatorYouTubePublishJobStore(root, Protector())
        val restartedEngine = CreatorYouTubeResumableUploadEngine(transport, restartedStore, 256 * 1024)
        val completed = kotlinx.coroutines.runBlocking { restartedEngine.upload(approved.id, media) }

        assertEquals(CreatorYouTubeJobState.UPLOADED_PRIVATE, completed.state)
        assertEquals("youtube-video-resumed-001", completed.youtubeVideoId)
        assertEquals(1, transport.sessionCreations)
        assertEquals(listOf(0L, 256L * 1024L, 512L * 1024L), transport.attemptedOffsets)
        assertNull(completed.uploadSessionUrl)
        assertEquals(0L, completed.uploadedBytes)
        assertEquals(CreatorYouTubeVisibility.PRIVATE, completed.visibility)
    }

    @Test
    fun sessionUrlMustBeAValidatedGoogleUploadCapability() {
        val root = temporary.newFolder("invalid-session")
        val media = temporary.newFile("documentary.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val approved = createApprovedJob(root, media)
        val store = CreatorYouTubePublishJobStore(root, Protector())
        store.beginUpload(approved.id)

        try {
            store.saveUploadSession(
                approved.id,
                "https://attacker.example/upload/youtube/v3/videos?upload_id=steal-token",
                media.length()
            )
            fail("Untrusted session origins must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun uploadOffsetCannotExceedTheSavedMediaLength() {
        val root = temporary.newFolder("offset-bound")
        val media = temporary.newFile("documentary.mp4").apply { writeBytes(ByteArray(4096) { 7 }) }
        val approved = createApprovedJob(root, media)
        val store = CreatorYouTubePublishJobStore(root, Protector())
        store.beginUpload(approved.id)
        store.saveUploadSession(
            approved.id,
            "https://www.googleapis.com/upload/youtube/v3/videos?upload_id=bounded-session",
            media.length()
        )

        try {
            store.recordUploadOffset(approved.id, media.length() + 1L)
            fail("Offsets beyond the MP4 length must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

 
    @Test
    fun expiredServerSessionClearsCheckpointAndRequiresFreshOwnerApproval() {
        val root = temporary.newFolder("expired-session")
        val media = temporary.newFile("documentary.mp4").apply {
            writeBytes(ByteArray(512 * 1024) { (it % 193).toByte() })
        }
        val approved = createApprovedJob(root, media)
        val store = CreatorYouTubePublishJobStore(root, Protector())
        var sessionCount = 0
        val expiredTransport = object : CreatorYouTubeResumableUploadTransport {
            override suspend fun createSession(metadata: CreatorYouTubeMetadata, totalBytes: Long): String {
                sessionCount += 1
                return "https://www.googleapis.com/upload/youtube/v3/videos?upload_id=expired-session"
            }

            override suspend fun querySession(
                sessionUrl: String,
                totalBytes: Long
            ): CreatorYouTubeUploadServerState {
                throw CreatorYouTubeUploadSessionExpiredException("Session expired in test.")
            }

            override suspend fun uploadChunk(
                sessionUrl: String,
                file: File,
                startOffset: Long,
                chunkBytes: Int,
                totalBytes: Long
            ): CreatorYouTubeUploadServerState = error("An expired session must never receive file bytes.")
        }
        val engine = CreatorYouTubeResumableUploadEngine(expiredTransport, store, 256 * 1024)

        try {
            kotlinx.coroutines.runBlocking { engine.upload(approved.id, media) }
            fail("An expired YouTube session must stop the transfer.")
        } catch (error: CreatorYouTubeUploadSessionExpiredException) {
            assertTrue(error.message!!.contains("expired"))
        }

        val failed = store.get(approved.id)!!
        assertEquals(CreatorYouTubeJobState.FAILED, failed.state)
        assertNull(failed.approval)
        assertNull(failed.uploadSessionUrl)
        assertEquals(0L, failed.uploadedBytes)
        assertEquals(0L, failed.uploadTotalBytes)
        assertEquals(1, sessionCount)

        try {
            kotlinx.coroutines.runBlocking { engine.upload(approved.id, media) }
            fail("A new session must not be created without fresh owner approval.")
        } catch (_: IllegalArgumentException) {
            // beginUpload rejects the cleared approval before another network session is created.
        }
        assertEquals(1, sessionCount)

        val now = System.currentTimeMillis()
        store.approve(
            approved.id,
            CreatorYouTubePublishApproval(
                approved.videoSha256, approved.metadataSha256, CreatorYouTubeVisibility.PRIVATE, now, true
            )
        )
        assertEquals(CreatorYouTubeJobState.APPROVED, store.get(approved.id)!!.state)
    }
