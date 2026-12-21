package com.deadshot.ai.core.workflow

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** OAuth implementation must use Google authorization, refresh tokens securely and never log tokens. */
interface CreatorYouTubeOAuthSession {
    suspend fun accessToken(): String?
    suspend fun grantedScopes(): Set<String>
    suspend fun isConnected(): Boolean
}

data class CreatorYouTubeAnalyticsSnapshot(
    val views: Long,
    val estimatedMinutesWatched: Double,
    val averageViewDurationSeconds: Double,
    val averageViewPercentage: Double,
    val subscribersGained: Long,
    val subscribersLost: Long,
    val fetchedAtEpochMillis: Long
)

/**
 * YouTube's resumable session URL is server-provided. Validate it before sending the
 * bearer token or video bytes so a malformed/redirected URL cannot exfiltrate credentials.
 */
internal fun validateYouTubeUploadSessionUrl(raw: String): URL {
    val url = URL(raw)
    require(url.protocol.equals("https", ignoreCase = true) &&
        url.host.equals("www.googleapis.com", ignoreCase = true) &&
        url.port in setOf(-1, 443) &&
        url.userInfo == null &&
        url.path == "/upload/youtube/v3/videos" &&
        url.query.orEmpty().split('&').any { it.startsWith("upload_id=") && it.length > "upload_id=".length }
    ) { "YouTube returned an invalid resumable upload session URL." }
    return url
}

/** Real YouTube Data API v3 and Analytics API v2 adapter. Requires an injected, authorized OAuth session. */
class CreatorYouTubeApiClient(
    private val session: CreatorYouTubeOAuthSession,
    private val now: () -> Long = System::currentTimeMillis,
    private val publishJobs: CreatorYouTubePublishJobStore? = null
) : CreatorYouTubeChannelManager, CreatorYouTubeResumableUploadTransport {

    /** The same resumable coordinator is used by the channel-manager upload path and runtime tools. */
    val resumableUploadEngine: CreatorYouTubeResumableUploadEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CreatorYouTubeResumableUploadEngine(
            transport = this,
            jobs = checkNotNull(publishJobs) {
                "A persistent encrypted YouTube publish-job store is required for resumable uploads."
            }
        )
    }

    override suspend fun grantedCapabilities(): Set<CreatorYouTubeCapability> {
        val scopes = session.grantedScopes()
        return buildSet {
            if (READ in scopes) addAll(setOf(CreatorYouTubeCapability.READ_CHANNEL, CreatorYouTubeCapability.READ_VIDEOS, CreatorYouTubeCapability.READ_COMMENTS))
            if (ANALYTICS in scopes) add(CreatorYouTubeCapability.READ_ANALYTICS)
            if (SCOPE_UPLOAD in scopes) add(CreatorYouTubeCapability.UPLOAD_VIDEO)
            if (MANAGE in scopes) addAll(setOf(CreatorYouTubeCapability.EDIT_VIDEO, CreatorYouTubeCapability.CHANGE_VISIBILITY, CreatorYouTubeCapability.SCHEDULE_VIDEO, CreatorYouTubeCapability.REPLY_COMMENT, CreatorYouTubeCapability.MODERATE_COMMENT, CreatorYouTubeCapability.MANAGE_PLAYLIST))
        }
    }

    override suspend fun channelProfile() = withContext(Dispatchers.IO) {
        val j = get(auth(READ), "$DATA/channels?part=snippet,statistics&mine=true").arr("items").optJSONObject(0)
            ?: error("No YouTube channel was returned for this Google account.")
        val s = j.optJSONObject("snippet") ?: JSONObject()
        val n = j.optJSONObject("statistics") ?: JSONObject()
        CreatorYouTubeChannelProfile(j.optString("id"), s.optString("title"), s.optString("description"),
            s.optString("customUrl").ifBlank { null }, n.num("subscriberCount"), n.num("videoCount"), n.num("viewCount"), now())
    }

    override suspend fun listVideos(pageToken: String?, pageSize: Int): CreatorYouTubePage<CreatorYouTubeVideoSummary> = withContext(Dispatchers.IO) {
        require(pageSize in 1..50)
        val t = auth(READ)
        val channel = get(t, "$DATA/channels?part=contentDetails&mine=true").arr("items").optJSONObject(0)
        val playlist = channel?.optJSONObject("contentDetails")?.optJSONObject("relatedPlaylists")?.optString("uploads").orEmpty()
        if (playlist.isBlank()) return@withContext CreatorYouTubePage(emptyList(), null, 0)
        val page = pageToken?.let { "&pageToken=${enc(it)}" }.orEmpty()
        val response = get(t, "$DATA/playlistItems?part=contentDetails&maxResults=$pageSize&playlistId=${enc(playlist)}$page")
        val ids = response.arr("items").strings("contentDetails", "videoId")
        val videos = if (ids.isEmpty()) emptyList() else
            get(t, "$DATA/videos?part=snippet,status,statistics&id=${enc(ids.joinToString(","))}").arr("items").objects().map { v ->
                val s = v.optJSONObject("snippet") ?: JSONObject()
                val st = v.optJSONObject("status") ?: JSONObject()
                val stats = v.optJSONObject("statistics") ?: JSONObject()
                CreatorYouTubeVideoSummary(v.optString("id"), s.optString("title"), s.optString("description"),
                    st.optString("privacyStatus").visibility(), s.optString("publishedAt").ifBlank { null },
                    st.optString("publishAt").ifBlank { null }, stats.num("viewCount"), stats.num("likeCount"), stats.num("commentCount"))
            }
        CreatorYouTubePage(videos, response.optString("nextPageToken").ifBlank { null },
            response.optJSONObject("pageInfo")?.optLong("totalResults"))
    }

    override suspend fun listComments(videoId: String, pageToken: String?, pageSize: Int): CreatorYouTubePage<CreatorYouTubeComment> = withContext(Dispatchers.IO) {
        require(videoId.isNotBlank() && pageSize in 1..100)
        val page = pageToken?.let { "&pageToken=${enc(it)}" }.orEmpty()
        val response = get(auth(READ), "$DATA/commentThreads?part=snippet&textFormat=plainText&maxResults=$pageSize&videoId=${enc(videoId)}$page")
        val comments = response.arr("items").objects().mapNotNull { thread ->
            val top = thread.optJSONObject("snippet")?.optJSONObject("topLevelComment") ?: return@mapNotNull null
            val s = top.optJSONObject("snippet") ?: JSONObject()
            CreatorYouTubeComment(top.optString("id"), videoId, s.optJSONObject("authorChannelId")?.optString("value"),
                s.optString("authorDisplayName"), s.optString("textDisplay"), s.optString("publishedAt"),
                s.optLong("likeCount"), thread.optJSONObject("snippet")?.optLong("totalReplyCount") ?: 0L, false)
        }
        CreatorYouTubePage(comments, response.optString("nextPageToken").ifBlank { null },
            response.optJSONObject("pageInfo")?.optLong("totalResults"))
    }

    override suspend fun replyToComment(commentId: String, text: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); require(text.isNotBlank())
        approve(approval, CreatorYouTubeActionKind.REPLY_COMMENT, commentId, sha(text))
        post(t, "$DATA/comments?part=snippet", JSONObject().put("snippet", JSONObject().put("parentId", commentId).put("textOriginal", text))).optString("id")
    }

    override suspend fun deleteComment(commentId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.DELETE_COMMENT, commentId, sha("delete:$commentId"))
        delete(t, "$DATA/comments?id=${enc(commentId)}")
    }

    override suspend fun holdComment(commentId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.HOLD_COMMENT, commentId, sha("hold:$commentId"))
        post(t, "$DATA/comments/setModerationStatus?id=${enc(commentId)}&moderationStatus=heldForReview"); Unit
    }

    override suspend fun markCommentAsSpam(commentId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.MARK_COMMENT_SPAM, commentId, sha("spam:$commentId"))
        post(t, "$DATA/comments/setModerationStatus?id=${enc(commentId)}&moderationStatus=rejected"); Unit
    }

    override suspend fun updateVideoMetadata(videoId: String, metadata: CreatorYouTubeMetadata, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); require(metadata.validate().isEmpty()) { metadata.validate().joinToString() }
        approve(approval, CreatorYouTubeActionKind.EDIT_METADATA, videoId, metadata.sha256())
        put(t, "$DATA/videos?part=snippet", JSONObject().put("id", videoId).put("snippet", JSONObject()
            .put("title", metadata.title).put("description", metadata.youtubeDescription()).put("tags", JSONArray(metadata.tags))
            .put("categoryId", metadata.categoryId).put("defaultLanguage", metadata.language))); Unit
    }

    override suspend fun changeVideoVisibility(videoId: String, visibility: CreatorYouTubeVisibility, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.CHANGE_VISIBILITY, videoId, sha("visibility:$visibility"))
        val v = get(t, "$DATA/videos?part=status&id=${enc(videoId)}").arr("items").optJSONObject(0) ?: error("Video not found.")
        val status = v.optJSONObject("status") ?: JSONObject()
        status.put("privacyStatus", visibility.api()).remove("publishAt")
        put(t, "$DATA/videos?part=status", JSONObject().put("id", videoId).put("status", status)); Unit
    }

    override suspend fun scheduleVideo(videoId: String, publishAtIso8601: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE)
        val publishAt = runCatching { java.time.Instant.parse(publishAtIso8601) }
            .getOrElse { throw IllegalArgumentException("Use a valid UTC ISO-8601 timestamp ending in Z.", it) }
        require(publishAt.toEpochMilli() > now()) { "Scheduled publish time must be in the future." }
        approve(approval, CreatorYouTubeActionKind.SCHEDULE, videoId, sha("schedule:$publishAtIso8601"))
        val v = get(t, "$DATA/videos?part=status&id=${enc(videoId)}").arr("items").optJSONObject(0) ?: error("Video not found.")
        val status = v.optJSONObject("status") ?: JSONObject()
        status.put("privacyStatus", "private").put("publishAt", publishAtIso8601)
        put(t, "$DATA/videos?part=status", JSONObject().put("id", videoId).put("status", status)); Unit
    }

    override suspend fun listPlaylists(pageToken: String?, pageSize: Int): CreatorYouTubePage<CreatorYouTubePlaylistSummary> = withContext(Dispatchers.IO) {
        require(pageSize in 1..50)
        val page = pageToken?.let { "&pageToken=${enc(it)}" }.orEmpty()
        val response = get(auth(READ), "$DATA/playlists?part=snippet,status,contentDetails&mine=true&maxResults=$pageSize$page")
        val playlists = response.arr("items").objects().map { item ->
            val snippet = item.optJSONObject("snippet") ?: JSONObject()
            val status = item.optJSONObject("status") ?: JSONObject()
            val details = item.optJSONObject("contentDetails") ?: JSONObject()
            CreatorYouTubePlaylistSummary(
                item.optString("id"), snippet.optString("title"), snippet.optString("description"),
                status.optString("privacyStatus").visibility(), details.num("itemCount")
            )
        }
        CreatorYouTubePage(playlists, response.optString("nextPageToken").ifBlank { null },
            response.optJSONObject("pageInfo")?.optLong("totalResults"))
    }

    override suspend fun createPlaylist(title: String, description: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); require(title.isNotBlank() && title.length <= 150)
        approve(approval, CreatorYouTubeActionKind.CREATE_PLAYLIST, "channel", sha("playlist:$title:$description"))
        post(t, "$DATA/playlists?part=snippet,status", JSONObject().put("snippet", JSONObject().put("title", title).put("description", description))
            .put("status", JSONObject().put("privacyStatus", "private"))).optString("id")
    }

    override suspend fun updatePlaylist(playlistId: String, title: String, description: String, visibility: CreatorYouTubeVisibility, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE)
        require(playlistId.isNotBlank() && title.isNotBlank() && title.length <= 150)
        val digest = sha("playlist-edit:$title:$description:$visibility")
        approve(approval, CreatorYouTubeActionKind.EDIT_PLAYLIST, playlistId, digest)
        put(t, "$DATA/playlists?part=snippet,status", JSONObject()
            .put("id", playlistId)
            .put("snippet", JSONObject().put("title", title).put("description", description))
            .put("status", JSONObject().put("privacyStatus", visibility.api())))
        Unit
    }

    override suspend fun deletePlaylist(playlistId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE)
        approve(approval, CreatorYouTubeActionKind.DELETE_PLAYLIST, playlistId, sha("playlist-delete:$playlistId"))
        delete(t, "$DATA/playlists?id=${enc(playlistId)}")
        Unit
    }

    override suspend fun addVideoToPlaylist(playlistId: String, videoId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.ADD_TO_PLAYLIST, playlistId, sha("playlist-add:$playlistId:$videoId"))
        post(t, "$DATA/playlistItems?part=snippet", JSONObject().put("snippet", JSONObject().put("playlistId", playlistId)
            .put("resourceId", JSONObject().put("kind", "youtube#video").put("videoId", videoId)))); Unit
    }

    override suspend fun removeVideoFromPlaylist(playlistItemId: String, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); approve(approval, CreatorYouTubeActionKind.REMOVE_FROM_PLAYLIST, playlistItemId, sha("playlist-remove:$playlistItemId"))
        delete(t, "$DATA/playlistItems?id=${enc(playlistItemId)}")
    }

    override suspend fun createSession(
        metadata: CreatorYouTubeMetadata,
        totalBytes: Long
    ): String = withContext(Dispatchers.IO) {
        require(totalBytes > 0L && metadata.validate().isEmpty())
        val token = auth(SCOPE_UPLOAD)
        val body = JSONObject().put("snippet", JSONObject()
            .put("title", metadata.title)
            .put("description", metadata.youtubeDescription())
            .put("tags", JSONArray(metadata.tags))
            .put("categoryId", metadata.categoryId))
            .put("status", JSONObject().put("privacyStatus", "private")
                .put("selfDeclaredMadeForKids", metadata.madeForKids))
        val connection = URL("$UPLOAD_URL/videos?uploadType=resumable&part=snippet,status")
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        connection.setRequestProperty("X-Upload-Content-Type", "video/mp4")
        connection.setRequestProperty("X-Upload-Content-Length", totalBytes.toString())
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            check(connection.responseCode in 200..299) { apiError(connection) }
            val location = connection.getHeaderField("Location")
                ?: error("YouTube did not return a resumable upload URL.")
            validateYouTubeUploadSessionUrl(location)
            location
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun querySession(
        sessionUrl: String,
        totalBytes: Long
    ): CreatorYouTubeUploadServerState = withContext(Dispatchers.IO) {
        require(totalBytes > 0L)
        val safeUrl = validateYouTubeUploadSessionUrl(sessionUrl)
        val token = auth(SCOPE_UPLOAD)
        val connection = safeUrl.openConnection() as HttpURLConnection
        connection.requestMethod = "PUT"
        connection.doOutput = true
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Range", "bytes */$totalBytes")
        connection.setFixedLengthStreamingMode(0)
        try {
            connection.outputStream.use { }
            readResumableState(connection)
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun uploadChunk(
        sessionUrl: String,
        file: File,
        startOffset: Long,
        chunkBytes: Int,
        totalBytes: Long
    ): CreatorYouTubeUploadServerState = withContext(Dispatchers.IO) {
        val safeUrl = validateYouTubeUploadSessionUrl(sessionUrl)
        require(file.isFile && file.canRead())
        require(totalBytes == file.length() && startOffset >= 0L && chunkBytes > 0)
        require(startOffset + chunkBytes.toLong() <= totalBytes)
        if (startOffset + chunkBytes.toLong() < totalBytes) {
            require(chunkBytes % CreatorYouTubeResumableUploadEngine.MIN_CHUNK_BYTES == 0) {
                "Non-final YouTube upload chunks must be aligned to 256 KiB."
            }
        }
        val token = auth(SCOPE_UPLOAD)
        val connection = safeUrl.openConnection() as HttpURLConnection
        connection.requestMethod = "PUT"
        connection.doOutput = true
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 120_000
        connection.setRequestProperty("Authorization", "Bearer $token")
        connection.setRequestProperty("Content-Type", "video/mp4")
        val lastOffset = startOffset + chunkBytes.toLong() - 1L
        connection.setRequestProperty("Content-Range", "bytes $startOffset-$lastOffset/$totalBytes")
        connection.setFixedLengthStreamingMode(chunkBytes)
        try {
            java.io.RandomAccessFile(file, "r").use { input ->
                input.seek(startOffset)
                connection.outputStream.use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var remaining = chunkBytes
                    while (remaining > 0) {
                        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count < 0) throw IOException("Unexpected end of MP4 while reading an upload chunk.")
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
            readResumableState(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun readResumableState(connection: HttpURLConnection): CreatorYouTubeUploadServerState {
        return when (val code = connection.responseCode) {
            308 -> {
                val range = connection.getHeaderField("Range")
                val nextOffset = if (range.isNullOrBlank()) 0L else {
                    val match = Regex("bytes=0-(\\d+)").matchEntire(range.trim())
                        ?: throw IOException("YouTube returned an invalid resumable Range header.")
                    match.groupValues[1].toLongOrNull()?.plus(1L)
                        ?: throw IOException("YouTube returned an invalid resumable byte offset.")
                }
                CreatorYouTubeUploadServerState.Incomplete(nextOffset)
            }
            200, 201 -> {
                val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val videoId = response.optString("id")
                if (videoId.isBlank()) throw IOException("YouTube completed the transfer without returning a video ID.")
                CreatorYouTubeUploadServerState.Complete(videoId)
            }
            404, 410 -> throw CreatorYouTubeUploadSessionExpiredException("YouTube resumable session expired; create a fresh session only after a new owner approval.")
            else -> throw IOException(apiError(connection).ifBlank { "YouTube upload failed with HTTP $code." })
        }
    }

    /**
     * Channel-manager uploads use the encrypted resumable job engine. The stable job ID is
     * derived from the exact MP4 and metadata hashes, so a repeated call resumes the same
     * private upload or returns its existing video instead of creating an accidental duplicate.
     */
    override suspend fun uploadVideo(
        file: File,
        metadata: CreatorYouTubeMetadata,
        visibility: CreatorYouTubeVisibility,
        approval: CreatorYouTubeChannelActionApproval
    ): CreatorYouTubeVideoSummary = withContext(Dispatchers.IO) {
        auth(SCOPE_UPLOAD)
        require(file.isFile && file.canRead() && file.length() > 0L &&
            file.extension.equals("mp4", ignoreCase = true)
        ) { "YouTube upload requires a readable MP4 file." }
        require(metadata.validate().isEmpty()) { metadata.validate().joinToString(" ") }
        require(visibility == CreatorYouTubeVisibility.PRIVATE) {
            "New uploads must be staged as private. Use a separate fresh owner approval to publish or schedule the uploaded video."
        }

        val fileHash = fileSha(file)
        val metadataHash = metadata.sha256()
        val payloadHash = sha("upload:$fileHash:$metadataHash:$visibility")
        approve(approval, CreatorYouTubeActionKind.UPLOAD, fileHash, payloadHash)

        val jobs = checkNotNull(publishJobs) {
            "The encrypted YouTube publish-job store is not configured; upload was not started."
        }
        val jobId = "yt-" + sha("youtube-publish:$fileHash:$metadataHash").take(48)
        var job = jobs.get(jobId)
        if (job != null) {
            require(job.videoPath == file.canonicalPath &&
                job.videoSha256.equals(fileHash, ignoreCase = true) &&
                job.metadataSha256.equals(metadataHash, ignoreCase = true)
            ) { "An existing upload job with this content key has a different media path or content snapshot." }
            // An existing YouTube video is authoritative. Never upload the same approved
            // content again merely because the caller repeated its upload request.
            if (!job.youtubeVideoId.isNullOrBlank()) {
                return@withContext CreatorYouTubeVideoSummary(
                    job.youtubeVideoId!!, job.metadata.title, job.metadata.description,
                    job.visibility, null, null, null, null, null
                )
            }
        } else {
            job = jobs.saveDraft(
                CreatorYouTubePublishJob(
                    id = jobId,
                    projectId = "youtube-publish",
                    videoPath = file.canonicalPath,
                    videoSha256 = fileHash,
                    metadata = metadata,
                    metadataSha256 = metadataHash,
                    visibility = CreatorYouTubeVisibility.PRIVATE
                )
            )
        }

        when (job.state) {
            CreatorYouTubeJobState.DRAFT,
            CreatorYouTubeJobState.APPROVED,
            CreatorYouTubeJobState.FAILED -> jobs.approve(
                jobId,
                CreatorYouTubePublishApproval(
                    videoSha256 = fileHash,
                    metadataSha256 = metadataHash,
                    visibility = CreatorYouTubeVisibility.PRIVATE,
                    approvedAtEpochMillis = approval.approvedAtEpochMillis,
                    ownerConfirmed = approval.ownerConfirmed,
                    expiresAtEpochMillis = approval.expiresAtEpochMillis
                )
            )
            CreatorYouTubeJobState.UPLOAD_PENDING -> Unit // The encrypted original approval remains bound to this exact pending transfer.
            CreatorYouTubeJobState.UPLOADED_PRIVATE,
            CreatorYouTubeJobState.PUBLISHED -> error("Uploaded job did not contain its required YouTube video ID.")
        }

        val uploaded = resumableUploadEngine.upload(jobId, file)
        val videoId = uploaded.youtubeVideoId
            ?: throw IOException("YouTube resumable transfer completed without a stored video ID.")
        CreatorYouTubeVideoSummary(
            videoId, metadata.title, metadata.description,
            CreatorYouTubeVisibility.PRIVATE, null, null, null, null, null
        )
    }

    override suspend fun uploadThumbnail(videoId: String, file: File, approval: CreatorYouTubeChannelActionApproval) = withContext(Dispatchers.IO) {
        val t = auth(MANAGE); require(file.isFile && file.length() in 1..2_000_000L)
        approve(approval, CreatorYouTubeActionKind.UPLOAD_THUMBNAIL, videoId, sha("thumbnail:$videoId:${fileSha(file)}"))
        require(videoId.isNotBlank())
        val c = URL("$UPLOAD_URL/thumbnails/set?videoId=${enc(videoId)}").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.instanceFollowRedirects = false
        c.setRequestProperty("Authorization", "Bearer $t")
        require(file.extension.lowercase() in setOf("jpg", "jpeg", "png")) { "Thumbnail must be JPG or PNG." }
        c.setRequestProperty("Content-Type", if (file.extension.equals("png", true)) "image/png" else "image/jpeg")
        try {
            file.inputStream().use { i -> c.outputStream.use { o -> i.copyTo(o) } }
            check(c.responseCode in 200..299) { apiError(c) }
        } finally { c.disconnect() }
    }

    override suspend fun analytics(startDate: String, endDate: String): CreatorYouTubeAnalyticsSnapshot = withContext(Dispatchers.IO) {
        val t = auth(ANALYTICS)
        require(startDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) && endDate.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
        val j = get(t, "$ANALYTICS_API/reports?ids=channel==MINE&startDate=$startDate&endDate=$endDate&metrics=views,estimatedMinutesWatched,averageViewDuration,averageViewPercentage,subscribersGained,subscribersLost")
        val row = j.optJSONArray("rows")?.optJSONArray(0)
        CreatorYouTubeAnalyticsSnapshot(row?.optLong(0) ?: 0, row?.optDouble(1) ?: 0.0, row?.optDouble(2) ?: 0.0,
            row?.optDouble(3) ?: 0.0, row?.optLong(4) ?: 0, row?.optLong(5) ?: 0, now())
    }

    private suspend fun auth(scope: String): String {
        check(session.isConnected()) { "Connect your Google/YouTube account first." }
        check(scope in session.grantedScopes()) { "Missing OAuth scope: $scope. Reconnect and grant this permission." }
        return session.accessToken()?.takeIf { it.isNotBlank() } ?: error("OAuth access token unavailable; reconnect.")
    }
    private fun approve(a: CreatorYouTubeChannelActionApproval, action: CreatorYouTubeActionKind, id: String, hash: String) {
        check(a.matches(action, id, hash, now())) { "Fresh owner approval for this exact YouTube action is required." }
    }
    private fun get(t: String, u: String) = request(t, u, "GET")
    private fun post(t: String, u: String, b: JSONObject = JSONObject()) = request(t, u, "POST", b)
    private fun put(t: String, u: String, b: JSONObject) = request(t, u, "PUT", b)
    private fun delete(t: String, u: String) { request(t, u, "DELETE") }
    private fun request(t: String, u: String, method: String, body: JSONObject? = null): JSONObject {
        val c = URL(u).openConnection() as HttpURLConnection
        c.requestMethod = method; c.instanceFollowRedirects = false; c.connectTimeout = 15000; c.readTimeout = 60000
        c.setRequestProperty("Authorization", "Bearer $t")
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json; charset=UTF-8") }
        try {
            if (body != null) c.outputStream.use { it.write(body.toString().toByteArray()) }
            check(c.responseCode in 200..299) { apiError(c) }
            val text = c.inputStream.bufferedReader().use { it.readText() }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally { c.disconnect() }
    }
    private fun apiError(c: HttpURLConnection): String {
        val detail = runCatching { (c.errorStream ?: c.inputStream).bufferedReader().use { it.readText() } }.getOrNull().orEmpty()
        return "YouTube API error ${c.responseCode}: ${detail.take(500)}"
    }
    private fun fileSha(f: File): String = f.inputStream().use { input ->
        val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(256 * 1024)
        while (true) { val n = input.read(b); if (n < 0) break; d.update(b, 0, n) }
        d.digest().joinToString("") { "%02x".format(it) }
    }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun JSONObject.arr(k: String) = optJSONArray(k) ?: JSONArray()
    private fun JSONObject.num(k: String): Long? = if (has(k) && !isNull(k)) optLong(k) else null
    private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray.strings(parent: String, key: String) = objects().mapNotNull { it.optJSONObject(parent)?.optString(key)?.takeIf(String::isNotBlank) }
    private fun String.visibility() = when (this) { "public" -> CreatorYouTubeVisibility.PUBLIC; "unlisted" -> CreatorYouTubeVisibility.UNLISTED; else -> CreatorYouTubeVisibility.PRIVATE }
    private fun CreatorYouTubeVisibility.api() = when (this) { CreatorYouTubeVisibility.PRIVATE -> "private"; CreatorYouTubeVisibility.UNLISTED -> "unlisted"; CreatorYouTubeVisibility.PUBLIC -> "public" }

    private companion object {
        const val DATA = "https://www.googleapis.com/youtube/v3"
        const val UPLOAD_URL = "https://www.googleapis.com/upload/youtube/v3"
        const val ANALYTICS_API = "https://youtubeanalytics.googleapis.com/v2"
        const val READ = "https://www.googleapis.com/auth/youtube.readonly"
        const val SCOPE_UPLOAD = "https://www.googleapis.com/auth/youtube.upload"
        const val MANAGE = "https://www.googleapis.com/auth/youtube"
        const val ANALYTICS = "https://www.googleapis.com/auth/yt-analytics.readonly"
    }
}
