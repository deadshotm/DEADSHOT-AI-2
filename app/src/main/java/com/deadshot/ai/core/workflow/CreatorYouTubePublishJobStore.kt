package com.deadshot.ai.core.workflow

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class CreatorYouTubeJobState { DRAFT, APPROVED, UPLOAD_PENDING, UPLOADED_PRIVATE, PUBLISHED, FAILED }

data class CreatorYouTubePublishJob(
    val id: String,
    val projectId: String,
    val videoPath: String,
    val videoSha256: String,
    val metadata: CreatorYouTubeMetadata,
    val metadataSha256: String,
    val visibility: CreatorYouTubeVisibility,
    val approval: CreatorYouTubePublishApproval? = null,
    val state: CreatorYouTubeJobState = CreatorYouTubeJobState.DRAFT,
    val youtubeVideoId: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val updatedAtEpochMillis: Long = System.currentTimeMillis(),
    /** Encrypted server-issued resumable session capability; never log or expose in UI. */
    val uploadSessionUrl: String? = null,
    val uploadedBytes: Long = 0L,
    val uploadTotalBytes: Long = 0L
)

/** Encrypted local journal for approval-bound YouTube upload jobs; OAuth tokens are never stored. */
class CreatorYouTubePublishJobStore(root: File, private val protector: CreatorProjectDataProtector) {
    private val directory = File(root, "youtube-publish-jobs")
    init { if (!directory.exists() && !directory.mkdirs()) throw IOException("Cannot create YouTube job journal.") }

    @Synchronized fun saveDraft(job: CreatorYouTubePublishJob): CreatorYouTubePublishJob {
        validateId(job.id); validateId(job.projectId)
        require(job.videoPath.isNotBlank() && job.videoPath.length <= 2_048)
        require(job.videoSha256.matches(Regex("[a-fA-F0-9]{64}")))
        require(job.metadataSha256.equals(job.metadata.sha256(), true)) { "Metadata digest does not match snapshot." }
        require(job.metadata.validate().isEmpty()) { job.metadata.validate().joinToString(" ") }
        val existing = get(job.id)
        if (existing != null && existing.state in setOf(
                CreatorYouTubeJobState.UPLOAD_PENDING,
                CreatorYouTubeJobState.UPLOADED_PRIVATE,
                CreatorYouTubeJobState.PUBLISHED,
                CreatorYouTubeJobState.FAILED
            )) {
            throw IllegalStateException(
                "This job has already started or finished. Re-approve/retry a failed job, or create a new job ID; never reset it to a fresh draft."
            )
        }
        val saved = job.copy(approval = null, state = CreatorYouTubeJobState.DRAFT,
            youtubeVideoId = null, attempts = 0, lastError = null, uploadSessionUrl = null,
            uploadedBytes = 0L, uploadTotalBytes = 0L, updatedAtEpochMillis = System.currentTimeMillis())
        write(saved); return saved
    }

    @Synchronized fun approve(id: String, receipt: CreatorYouTubePublishApproval): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(
            job.state in setOf(
                CreatorYouTubeJobState.DRAFT,
                CreatorYouTubeJobState.APPROVED,
                CreatorYouTubeJobState.FAILED
            ) && job.youtubeVideoId == null
        ) {
            "Only an unstarted draft/approved job or a failed upload without a video ID can receive refreshed upload approval."
        }
        require(job.metadata.validate().isEmpty())
        require(job.metadataSha256.equals(job.metadata.sha256(), true)) { "Metadata snapshot has changed." }
        require(receipt.matches(job.videoSha256, job.metadataSha256, job.visibility)) {
            "Approval does not match exact content and visibility."
        }
        require(receipt.approvedAtEpochMillis in 1L..(System.currentTimeMillis() + 60_000L))
        require(receipt.expiresAtEpochMillis in (System.currentTimeMillis() + 1L)..(System.currentTimeMillis() + 15L * 60L * 1000L))
        return job.copy(approval = receipt, state = CreatorYouTubeJobState.APPROVED,
            updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    @Synchronized fun beginUpload(id: String): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.APPROVED || job.state == CreatorYouTubeJobState.FAILED)
        require(job.metadataSha256.equals(job.metadata.sha256(), true)) { "Metadata snapshot has changed." }
        val receipt = job.approval ?: throw IllegalStateException("Owner approval required.")
        require(receipt.matches(job.videoSha256, job.metadataSha256, job.visibility)) { "Approval is stale." }
        return job.copy(state = CreatorYouTubeJobState.UPLOAD_PENDING, attempts = job.attempts + 1,
            lastError = null, updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    /**
     * Continue an already-approved PRIVATE upload after process death. Expiry is not re-applied
     * to the in-flight private transfer: the exact content/metadata/visibility binding is still
     * checked, while any public/unlisted transition always needs a fresh expiring approval.
     */
    @Synchronized fun resumeUpload(id: String): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING && job.visibility == CreatorYouTubeVisibility.PRIVATE) {
            "Only an in-progress private upload can be resumed."
        }
        require(job.metadataSha256.equals(job.metadata.sha256(), true)) { "Metadata snapshot has changed." }
        val receipt = job.approval ?: throw IllegalStateException("Original owner upload approval is missing.")
        require(receipt.ownerConfirmed && receipt.videoSha256.equals(job.videoSha256, true) &&
            receipt.metadataSha256.equals(job.metadataSha256, true) && receipt.visibility == CreatorYouTubeVisibility.PRIVATE) {
            "The saved upload approval does not match this exact private upload."
        }
        return job.copy(lastError = null, updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    /** Persist the Google-issued resumable URL only inside the encrypted job journal. */
    @Synchronized fun saveUploadSession(id: String, sessionUrl: String, totalBytes: Long): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING)
        validateYouTubeUploadSessionUrl(sessionUrl)
        require(totalBytes > 0L) { "Upload size must be positive." }
        if (job.uploadSessionUrl == sessionUrl) {
            require(job.uploadTotalBytes == totalBytes) { "The resumed file size changed." }
            return job
        }
        return job.copy(uploadSessionUrl = sessionUrl, uploadedBytes = 0L, uploadTotalBytes = totalBytes,
            lastError = null, updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    /** The server's Range response is authoritative and may correct a stale local checkpoint. */
    @Synchronized fun recordUploadOffset(id: String, acknowledgedBytes: Long): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING && job.uploadSessionUrl != null)
        require(acknowledgedBytes in 0L..job.uploadTotalBytes) { "YouTube acknowledged an invalid upload offset." }
        return job.copy(uploadedBytes = acknowledgedBytes, lastError = null,
            updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    /** A server-expired session cannot be resumed; require an explicit fresh owner approval. */
    @Synchronized fun invalidateExpiredUploadSession(id: String, reason: String): CreatorYouTubePublishJob {
        require(reason.isNotBlank())
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING)
        return job.copy(
            state = CreatorYouTubeJobState.FAILED,
            approval = null,
            uploadSessionUrl = null,
            uploadedBytes = 0L,
            uploadTotalBytes = 0L,
            lastError = reason.take(1_000),
            updatedAtEpochMillis = System.currentTimeMillis()
        ).also(::write)
    }

    /** Keep the pending session intact on network interruption so the next run can query and resume it. */
    @Synchronized fun recordUploadInterruption(id: String, reason: String): CreatorYouTubePublishJob {
        require(reason.isNotBlank())
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING)
        return job.copy(lastError = reason.take(1_000), updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    @Synchronized fun markUploadedPrivate(id: String, videoId: String): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOAD_PENDING && videoId.isNotBlank())
        return job.copy(state = CreatorYouTubeJobState.UPLOADED_PRIVATE, youtubeVideoId = videoId,
            visibility = CreatorYouTubeVisibility.PRIVATE, uploadSessionUrl = null, uploadedBytes = 0L,
            uploadTotalBytes = 0L, lastError = null, updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    /** Public/unlisted transition requires a fresh approval bound to the exact uploaded media and metadata. */
    @Synchronized fun approveVisibilityChange(id: String, receipt: CreatorYouTubePublishApproval): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.UPLOADED_PRIVATE)
        require(receipt.visibility != CreatorYouTubeVisibility.PRIVATE)
        require(receipt.matches(job.videoSha256, job.metadataSha256, receipt.visibility))
        require(receipt.approvedAtEpochMillis in 1L..(System.currentTimeMillis() + 60_000L))
        require(receipt.expiresAtEpochMillis in (System.currentTimeMillis() + 1L)..(System.currentTimeMillis() + 15L * 60L * 1000L))
        return job.copy(visibility = receipt.visibility, approval = receipt, state = CreatorYouTubeJobState.APPROVED,
            updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    @Synchronized fun markPublished(id: String): CreatorYouTubePublishJob {
        val job = get(id) ?: throw IOException("Publish job not found.")
        require(job.state == CreatorYouTubeJobState.APPROVED && job.visibility != CreatorYouTubeVisibility.PRIVATE)
        val receipt = job.approval ?: throw IllegalStateException("Fresh visibility approval required.")
        require(receipt.matches(job.videoSha256, job.metadataSha256, job.visibility))
        return job.copy(state = CreatorYouTubeJobState.PUBLISHED,
            updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    @Synchronized fun markFailed(id: String, reason: String): CreatorYouTubePublishJob {
        require(reason.isNotBlank())
        val job = get(id) ?: throw IOException("Publish job not found.")
        return job.copy(state = CreatorYouTubeJobState.FAILED, approval = null, lastError = reason.take(1_000),
            updatedAtEpochMillis = System.currentTimeMillis()).also(::write)
    }

    @Synchronized fun get(id: String): CreatorYouTubePublishJob? = runCatching {
        validateId(id)
        val file = File(directory, id + ".json")
        if (!file.isFile || file.length() > 256_000L) return null
        val json = JSONObject(String(protector.decrypt(file.readBytes()), Charsets.UTF_8))
        val a = json.optJSONObject("approval")
        CreatorYouTubePublishJob(
            id = json.getString("id"), projectId = json.getString("project"), videoPath = json.getString("path"),
            videoSha256 = json.getString("video_hash"), metadata = readMetadata(json.getJSONObject("metadata")),
            metadataSha256 = json.getString("metadata_hash"), visibility = CreatorYouTubeVisibility.valueOf(json.getString("visibility")),
            approval = a?.let { CreatorYouTubePublishApproval(it.getString("video"), it.getString("metadata"),
                CreatorYouTubeVisibility.valueOf(it.getString("visibility")), it.getLong("at"), it.getBoolean("confirmed"),
                it.optLong("expires", it.getLong("at") + 10L * 60L * 1000L)) },
            state = CreatorYouTubeJobState.valueOf(json.getString("state")),
            youtubeVideoId = if (json.isNull("youtube_id")) null else json.getString("youtube_id"),
            attempts = json.optInt("attempts"), lastError = if (json.isNull("error")) null else json.getString("error"),
            updatedAtEpochMillis = json.getLong("updated"),
            uploadSessionUrl = if (json.isNull("upload_session")) null else json.getString("upload_session"),
            uploadedBytes = json.optLong("uploaded_bytes", 0L),
            uploadTotalBytes = json.optLong("upload_total_bytes", 0L)
        )
    }.getOrNull()

    @Synchronized fun list(): List<CreatorYouTubePublishJob> =
        directory.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { get(it.nameWithoutExtension) }
            .sortedByDescending { it.updatedAtEpochMillis }

    private fun write(job: CreatorYouTubePublishJob) {
        val target = File(directory, job.id + ".json")
        val temp = File.createTempFile(".publish-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { it.write(protector.encrypt(encode(job).toString().toByteArray(Charsets.UTF_8))); it.fd.sync() }
            try { Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: Exception) { Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { if (temp.exists()) temp.delete() }
    }

    private fun encode(j: CreatorYouTubePublishJob) = JSONObject()
        .put("id", j.id).put("project", j.projectId).put("path", j.videoPath).put("video_hash", j.videoSha256)
        .put("metadata_hash", j.metadataSha256).put("visibility", j.visibility.name).put("state", j.state.name)
        .put("metadata", metadataJson(j.metadata))
        .put("approval", j.approval?.let { a -> JSONObject().put("video", a.videoSha256).put("metadata", a.metadataSha256)
            .put("visibility", a.visibility.name).put("at", a.approvedAtEpochMillis)
            .put("expires", a.expiresAtEpochMillis).put("confirmed", a.ownerConfirmed) } ?: JSONObject.NULL)
        .put("youtube_id", j.youtubeVideoId ?: JSONObject.NULL).put("attempts", j.attempts)
        .put("error", j.lastError ?: JSONObject.NULL).put("updated", j.updatedAtEpochMillis)
        .put("upload_session", j.uploadSessionUrl ?: JSONObject.NULL)
        .put("uploaded_bytes", j.uploadedBytes).put("upload_total_bytes", j.uploadTotalBytes)

    private fun metadataJson(m: CreatorYouTubeMetadata) = JSONObject()
        .put("title", m.title).put("description", m.description).put("hashtags", JSONArray(m.hashtags))
        .put("tags", JSONArray(m.tags))
        .put("chapters", JSONArray().also { a -> m.chapters.forEach { a.put(JSONObject().put("seconds", it.startSeconds).put("label", it.label)) } })
        .put("points", JSONArray(m.keyPoints)).put("category", m.categoryId).put("language", m.language)
        .put("kids", m.madeForKids).put("thumbnail", m.thumbnailPath ?: JSONObject.NULL)

    private fun readMetadata(o: JSONObject): CreatorYouTubeMetadata {
        fun strings(key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getString(it) } }
        val chapters = o.getJSONArray("chapters")
        return CreatorYouTubeMetadata(o.getString("title"), o.getString("description"), strings("hashtags"), strings("tags"),
            (0 until chapters.length()).map { chapters.getJSONObject(it).let { c -> CreatorYouTubeChapter(c.getLong("seconds"), c.getString("label")) } },
            strings("points"), o.getString("category"), o.getString("language"), o.getBoolean("kids"),
            if (o.isNull("thumbnail")) null else o.getString("thumbnail"))
    }

    private fun validateId(id: String) { require(id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Invalid job/project ID." } }
}
