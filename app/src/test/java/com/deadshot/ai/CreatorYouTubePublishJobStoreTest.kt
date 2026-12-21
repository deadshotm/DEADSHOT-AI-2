package com.deadshot.ai

import com.deadshot.ai.core.workflow.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CreatorYouTubePublishJobStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Protector : CreatorProjectDataProtector {
        override fun encrypt(plaintext: ByteArray) = plaintext.reversedArray()
        override fun decrypt(ciphertext: ByteArray) = ciphertext.reversedArray()
    }

    private fun metadata() = CreatorYouTubeMetadata(
        title = "Venus: Earth's Evil Twin", description = "Science documentary with reviewed sources.",
        hashtags = listOf("#Venus", "#SpaceScience"), tags = listOf("Venus", "planet documentary"),
        chapters = listOf(CreatorYouTubeChapter(0, "The mystery"), CreatorYouTubeChapter(45, "A hostile world")),
        keyPoints = listOf("Venus has an extreme greenhouse atmosphere."),
        categoryId = "27", language = "en", madeForKids = false, thumbnailPath = null
    )

    private fun job() = CreatorYouTubePublishJob(
        id = "youtube-job-001", projectId = "venus-project", videoPath = "/app-private/final.mp4",
        videoSha256 = "a".repeat(64), metadata = metadata(), metadataSha256 = metadata().sha256(),
        visibility = CreatorYouTubeVisibility.PRIVATE
    )

    private fun approval(visibility: CreatorYouTubeVisibility = CreatorYouTubeVisibility.PRIVATE) =
        CreatorYouTubePublishApproval("a".repeat(64), metadata().sha256(), visibility, System.currentTimeMillis(), true)

    @Test fun encryptedJournalPersistsFullMetadataAndListsIt() {
        val root = temporary.newFolder()
        val store = CreatorYouTubePublishJobStore(root, Protector())
        val saved = store.saveDraft(job())
        assertEquals(CreatorYouTubeJobState.DRAFT, saved.state)
        assertEquals(saved, store.get(saved.id))
        assertEquals(saved.id, store.list().single().id)
        val disk = root.resolve("youtube-publish-jobs/youtube-job-001.json").readText()
        assertFalse(disk.contains("youtube-job-001"))
        assertFalse(disk.contains("Venus: Earth's Evil Twin"))
    }

    @Test fun uploadCannotBeginWithoutExactOwnerApproval() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job())
        try { store.beginUpload("youtube-job-001"); fail("Approval required.") }
        catch (_: IllegalArgumentException) { }
        store.approve("youtube-job-001", approval())
        assertEquals(CreatorYouTubeJobState.UPLOAD_PENDING, store.beginUpload("youtube-job-001").state)
        assertEquals(1, store.get("youtube-job-001")!!.attempts)
    }

    @Test fun failedUploadRequiresFreshApprovalBeforeRetry() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job()); store.approve("youtube-job-001", approval())
        store.beginUpload("youtube-job-001"); store.markFailed("youtube-job-001", "Network interrupted")
        try { store.beginUpload("youtube-job-001"); fail("Failure must invalidate the old approval.") }
        catch (_: IllegalStateException) { }
        store.approve("youtube-job-001", approval())
        assertEquals(CreatorYouTubeJobState.UPLOAD_PENDING, store.beginUpload("youtube-job-001").state)
        assertEquals(2, store.get("youtube-job-001")!!.attempts)
    }

    @Test fun changedVideoCreatesUnapprovedDraft() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job()); store.approve("youtube-job-001", approval())
        val changed = job().copy(videoSha256 = "c".repeat(64))
        val draft = store.saveDraft(changed)
        assertEquals(CreatorYouTubeJobState.DRAFT, draft.state)
        assertNull(draft.approval)
        try { store.beginUpload("youtube-job-001"); fail("Old approval must not be reusable.") }
        catch (_: IllegalArgumentException) { }
    }


    @Test fun expiredPublishApprovalCannotBeStored() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job())
        val expired = approval().copy(expiresAtEpochMillis = System.currentTimeMillis() - 1L)
        try {
            store.approve("youtube-job-001", expired)
            fail("Expired approval must be rejected.")
        } catch (_: IllegalArgumentException) { }
    }


    @Test fun publishedJobCannotBeResetAndUploadedAgain() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job())
        store.approve("youtube-job-001", approval())
        store.beginUpload("youtube-job-001")
        store.markUploadedPrivate("youtube-job-001", "youtube-video-123")
        store.approveVisibilityChange("youtube-job-001", approval(CreatorYouTubeVisibility.PUBLIC))
        store.markPublished("youtube-job-001")
        try {
            store.saveDraft(job())
            fail("A published job must never be reset to DRAFT.")
        } catch (_: IllegalStateException) { }
        try {
            store.approve("youtube-job-001", approval())
            fail("A published job must not receive a new upload approval.")
        } catch (_: IllegalArgumentException) { }
    }


    @Test fun anUnstartedApprovedJobCanReceiveFreshOwnerApprovalButPendingUploadCannot() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        store.saveDraft(job())
        val first = approval()
        store.approve("youtube-job-001", first)
        val refreshedAt = System.currentTimeMillis()
        val refreshed = approval().copy(approvedAtEpochMillis = refreshedAt - 100L,
            expiresAtEpochMillis = refreshedAt + 8L * 60L * 1000L)
        val afterRefresh = store.approve("youtube-job-001", refreshed)
        assertEquals(CreatorYouTubeJobState.APPROVED, afterRefresh.state)
        assertEquals(refreshed, afterRefresh.approval)

        store.beginUpload("youtube-job-001")
        try {
            store.approve("youtube-job-001", approval())
            fail("An in-progress upload cannot have its approval silently replaced.")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun metadataSnapshotMustMatchItsDigest() {
        val store = CreatorYouTubePublishJobStore(temporary.newFolder(), Protector())
        val changed = job().copy(metadata = metadata().copy(title = "Edited title"))
        try { store.saveDraft(changed); fail("Changed metadata requires a new digest.") }
        catch (_: IllegalArgumentException) { }
    }
}
