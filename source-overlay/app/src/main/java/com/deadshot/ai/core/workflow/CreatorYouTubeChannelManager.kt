package com.deadshot.ai.core.workflow

/**
 * Full-channel operating contract for DEADSHOT.
 *
 * This is the app-side boundary for an OAuth-backed YouTube Data API / Analytics API adapter.
 * It deliberately contains no credentials and does not pretend that an API adapter is already
 * connected. Every mutation carries an owner approval bound to its exact payload.
 */
enum class CreatorYouTubeCapability {
    READ_CHANNEL, READ_VIDEOS, READ_COMMENTS, READ_ANALYTICS,
    UPLOAD_VIDEO, EDIT_VIDEO, CHANGE_VISIBILITY, SCHEDULE_VIDEO,
    REPLY_COMMENT, MODERATE_COMMENT, MANAGE_PLAYLIST
}

enum class CreatorYouTubeActionKind {
    UPLOAD, UPLOAD_THUMBNAIL, EDIT_METADATA, CHANGE_VISIBILITY, SCHEDULE,
    REPLY_COMMENT, DELETE_COMMENT, HOLD_COMMENT, MARK_COMMENT_SPAM,
    CREATE_PLAYLIST, EDIT_PLAYLIST, DELETE_PLAYLIST, ADD_TO_PLAYLIST, REMOVE_FROM_PLAYLIST
}

enum class CreatorYouTubeApprovalMode { READ_ONLY, OWNER_APPROVAL, PREAPPROVED_RULE }

data class CreatorYouTubeChannelProfile(
    val channelId: String,
    val title: String,
    val description: String,
    val customUrl: String?,
    val subscriberCount: Long?,
    val videoCount: Long?,
    val viewCount: Long?,
    val fetchedAtEpochMillis: Long
)

data class CreatorYouTubeComment(
    val commentId: String,
    val videoId: String,
    val authorChannelId: String?,
    val authorDisplayName: String,
    val text: String,
    val publishedAt: String,
    val likeCount: Long,
    val replyCount: Long,
    val isHeldForReview: Boolean
)

data class CreatorYouTubePlaylistSummary(
    val playlistId: String,
    val title: String,
    val description: String,
    val privacy: CreatorYouTubeVisibility,
    val itemCount: Long?
)

data class CreatorYouTubePage<T>(
    val items: List<T>,
    val nextPageToken: String?,
    val totalResults: Long?
)

data class CreatorYouTubeCommentReplyDraft(
    val commentId: String,
    val originalTextSha256: String,
    val replyText: String,
    val generatedAtEpochMillis: Long,
    val requiresOwnerReview: Boolean = true
)

data class CreatorYouTubeVideoSummary(
    val videoId: String,
    val title: String,
    val description: String,
    val visibility: CreatorYouTubeVisibility,
    val publishedAt: String?,
    val scheduledAt: String?,
    val viewCount: Long?,
    val likeCount: Long?,
    val commentCount: Long?
)

data class CreatorYouTubeChannelActionApproval(
    val action: CreatorYouTubeActionKind,
    val resourceId: String,
    val payloadSha256: String,
    val approvedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val ownerConfirmed: Boolean
) {
    fun matches(
        expectedAction: CreatorYouTubeActionKind,
        expectedResourceId: String,
        expectedPayloadSha256: String,
        nowEpochMillis: Long
    ): Boolean = ownerConfirmed &&
        action == expectedAction &&
        resourceId == expectedResourceId &&
        payloadSha256.equals(expectedPayloadSha256, ignoreCase = true) &&
        approvedAtEpochMillis <= nowEpochMillis &&
        expiresAtEpochMillis >= nowEpochMillis
}

data class CreatorYouTubeChannelAction(
    val action: CreatorYouTubeActionKind,
    val resourceId: String,
    val payloadSha256: String,
    val approval: CreatorYouTubeChannelActionApproval?
)

/** Shared mutation gate. Read-only operations do not use this gate. */
object CreatorYouTubeChannelActionGate {
    fun validate(action: CreatorYouTubeChannelAction, nowEpochMillis: Long): List<String> = buildList {
        if (action.resourceId.isBlank()) add("A YouTube resource ID is required.")
        if (action.payloadSha256.isBlank()) add("A canonical payload digest is required.")
        val approval = action.approval
        if (approval == null || !approval.matches(
                action.action, action.resourceId, action.payloadSha256, nowEpochMillis
            )
        ) add("Fresh owner approval for this exact channel action is required.")
    }
}

/**
 * Implement with Google's supported OAuth authorization and YouTube APIs.
 * Implementations must check granted scopes before each operation and must not log tokens.
 */
interface CreatorYouTubeChannelManager {
    suspend fun grantedCapabilities(): Set<CreatorYouTubeCapability>
    suspend fun channelProfile(): CreatorYouTubeChannelProfile
    suspend fun uploadVideo(file: java.io.File, metadata: CreatorYouTubeMetadata, visibility: CreatorYouTubeVisibility, approval: CreatorYouTubeChannelActionApproval): CreatorYouTubeVideoSummary
    suspend fun uploadThumbnail(videoId: String, file: java.io.File, approval: CreatorYouTubeChannelActionApproval)
    suspend fun analytics(startDate: String, endDate: String): CreatorYouTubeAnalyticsSnapshot
    suspend fun listVideos(pageToken: String? = null, pageSize: Int = 25): CreatorYouTubePage<CreatorYouTubeVideoSummary>
    suspend fun listComments(videoId: String, pageToken: String? = null, pageSize: Int = 100): CreatorYouTubePage<CreatorYouTubeComment>
    suspend fun replyToComment(commentId: String, text: String, approval: CreatorYouTubeChannelActionApproval): String
    suspend fun deleteComment(commentId: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun holdComment(commentId: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun markCommentAsSpam(commentId: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun updateVideoMetadata(videoId: String, metadata: CreatorYouTubeMetadata, approval: CreatorYouTubeChannelActionApproval)
    suspend fun changeVideoVisibility(videoId: String, visibility: CreatorYouTubeVisibility, approval: CreatorYouTubeChannelActionApproval)
    suspend fun scheduleVideo(videoId: String, publishAtIso8601: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun listPlaylists(pageToken: String? = null, pageSize: Int = 25): CreatorYouTubePage<CreatorYouTubePlaylistSummary>
    suspend fun createPlaylist(title: String, description: String, approval: CreatorYouTubeChannelActionApproval): String
    suspend fun updatePlaylist(playlistId: String, title: String, description: String, visibility: CreatorYouTubeVisibility, approval: CreatorYouTubeChannelActionApproval)
    suspend fun deletePlaylist(playlistId: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun addVideoToPlaylist(playlistId: String, videoId: String, approval: CreatorYouTubeChannelActionApproval)
    suspend fun removeVideoFromPlaylist(playlistItemId: String, approval: CreatorYouTubeChannelActionApproval)
}

/**
 * Automation defaults: observation and analysis may run unattended; public-facing or destructive
 * actions require fresh owner approval. A rule may pre-approve only narrowly scoped, reversible
 * actions with an explicit expiry and exact payload digest.
 */
object CreatorYouTubeAutomationPolicy {
    fun approvalMode(action: CreatorYouTubeActionKind): CreatorYouTubeApprovalMode = when (action) {
        CreatorYouTubeActionKind.UPLOAD,
        CreatorYouTubeActionKind.UPLOAD_THUMBNAIL,
        CreatorYouTubeActionKind.EDIT_METADATA,
        CreatorYouTubeActionKind.CHANGE_VISIBILITY,
        CreatorYouTubeActionKind.SCHEDULE,
        CreatorYouTubeActionKind.REPLY_COMMENT,
        CreatorYouTubeActionKind.DELETE_COMMENT,
        CreatorYouTubeActionKind.HOLD_COMMENT,
        CreatorYouTubeActionKind.MARK_COMMENT_SPAM,
        CreatorYouTubeActionKind.CREATE_PLAYLIST,
        CreatorYouTubeActionKind.EDIT_PLAYLIST,
        CreatorYouTubeActionKind.DELETE_PLAYLIST,
        CreatorYouTubeActionKind.ADD_TO_PLAYLIST,
        CreatorYouTubeActionKind.REMOVE_FROM_PLAYLIST -> CreatorYouTubeApprovalMode.OWNER_APPROVAL
    }
}
