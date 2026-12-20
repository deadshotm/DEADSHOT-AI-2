package com.deadshot.ai.core.workflow

/**
 * Approval-bound YouTube publication contract.
 *
 * Metadata is prepared locally before the user reviews it. A publication approval is bound to
 * both the exact video SHA-256 and metadata SHA-256, so edits or replacement media invalidate it.
 * Implementations must obtain OAuth consent through Google's supported Android flow and must
 * never publish, schedule, or change visibility without a fresh matching approval.
 */
data class CreatorYouTubeMetadata(
    val title: String,
    val description: String,
    val hashtags: List<String>,
    val tags: List<String>,
    val chapters: List<CreatorYouTubeChapter>,
    val keyPoints: List<String>,
    val categoryId: String,
    val language: String,
    val madeForKids: Boolean,
    val thumbnailPath: String?
) {
    fun validate(): List<String> = buildList {
        if (title.isBlank()) add("Title is required.")
        if (title.length > 100) add("YouTube title exceeds 100 characters.")
        if (description.isBlank()) add("Description is required.")
        if (youtubeDescription().length > 5_000) add("Description, chapters and hashtags exceed YouTube's 5,000-character limit.")
        if (hashtags.size > 15) add("YouTube supports at most 15 hashtags per video description.")
        if (tags.sumOf { it.length + 1 } > 500) add("Combined YouTube search tags exceed 500 characters.")
        if (hashtags.any { !it.startsWith("#") || it.any(Char::isWhitespace) }) add("Hashtags must start with # and contain no spaces.")
        if (chapters.any { it.startSeconds < 0L || it.label.isBlank() }) add("Chapter timestamps and labels must be valid.")
        if (chapters.zipWithNext().any { (a, b) -> b.startSeconds <= a.startSeconds }) add("Chapters must be strictly chronological.")
        if (keyPoints.any { it.isBlank() }) add("Key points cannot be blank.")
        if (categoryId.isBlank()) add("YouTube category is required.")
        if (language.isBlank()) add("Video language is required.")
    }
}

data class CreatorYouTubeChapter(val startSeconds: Long, val label: String)

enum class CreatorYouTubeVisibility { PRIVATE, UNLISTED, PUBLIC }

data class CreatorYouTubePublishApproval(
    val videoSha256: String,
    val metadataSha256: String,
    val visibility: CreatorYouTubeVisibility,
    val approvedAtEpochMillis: Long,
    val ownerConfirmed: Boolean,
    val expiresAtEpochMillis: Long = approvedAtEpochMillis + 10L * 60L * 1000L
) {
    fun matches(
        videoHash: String,
        metadataHash: String,
        requestedVisibility: CreatorYouTubeVisibility,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): Boolean = ownerConfirmed &&
            approvedAtEpochMillis <= nowEpochMillis &&
            expiresAtEpochMillis >= nowEpochMillis &&
            expiresAtEpochMillis > approvedAtEpochMillis &&
            videoSha256.equals(videoHash, ignoreCase = true) &&
            metadataSha256.equals(metadataHash, ignoreCase = true) &&
            visibility == requestedVisibility
}

data class CreatorYouTubePublishRequest(
    val videoPath: String,
    val videoSha256: String,
    val metadata: CreatorYouTubeMetadata,
    val metadataSha256: String,
    val visibility: CreatorYouTubeVisibility,
    val approval: CreatorYouTubePublishApproval
)

data class CreatorYouTubePublishResult(
    val videoId: String,
    val watchUrl: String,
    val uploadedAtEpochMillis: Long,
    val visibility: CreatorYouTubeVisibility
)

/** OAuth-backed adapter is intentionally separate from metadata generation and UI approval. */
interface CreatorYouTubePublisher {
    suspend fun isAuthorized(): Boolean
    suspend fun authorize(): Boolean
    suspend fun publish(request: CreatorYouTubePublishRequest): CreatorYouTubePublishResult
}

/** The final gate shared by the UI and any future background publisher. */
object CreatorYouTubePublishGate {
    fun validate(request: CreatorYouTubePublishRequest): List<String> = buildList {
        if (request.videoPath.isBlank()) add("Video file path is missing.")
        if (request.videoSha256.isBlank()) add("Video SHA-256 is missing.")
        addAll(request.metadata.validate())
        if (request.metadataSha256.isBlank()) add("Metadata SHA-256 is missing.")
        if (request.metadataSha256.isNotBlank() &&
            !request.metadataSha256.equals(request.metadata.sha256(), ignoreCase = true)
        ) {
            add("Metadata SHA-256 does not match the exact metadata payload.")
        }
        if (!request.approval.matches(request.videoSha256, request.metadataSha256, request.visibility)) {
            add("A fresh owner approval for this exact video, metadata and visibility is required.")
        }
    }
}


/** Materializes supported chapters and hashtags into the actual YouTube description field. */
fun CreatorYouTubeMetadata.youtubeDescription(): String {
    val sections = mutableListOf<String>()
    val validChapters = chapters.size >= 3 &&
        chapters.firstOrNull()?.startSeconds == 0L &&
        chapters.zipWithNext().all { (a, b) -> b.startSeconds - a.startSeconds >= 10L }
    if (validChapters) {
        sections += "Chapters"
        sections += chapters.joinToString("\n") { chapter ->
            val hours = chapter.startSeconds / 3600L
            val minutes = (chapter.startSeconds % 3600L) / 60L
            val seconds = chapter.startSeconds % 60L
            val timestamp = if (hours > 0L) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%d:%02d".format(minutes, seconds)
            }
            "$timestamp ${chapter.label}"
        }
    }
    val missingHashtags = hashtags.distinct().filterNot { description.contains(it, ignoreCase = true) }.take(15)
    if (missingHashtags.isNotEmpty()) sections += missingHashtags.joinToString(" ")
    val suffix = sections.joinToString("\n\n")
    val base = description.trim()
    if (suffix.isBlank()) return base
    return base.trimEnd() + "\n\n" + suffix
}

/** Stable canonical digest used to bind owner approval to the exact reviewed metadata snapshot. */
fun CreatorYouTubeMetadata.sha256(): String {
    val canonical = buildString {
        append(title.length).append(':').append(title)
        append(description.length).append(':').append(description)
        hashtags.forEach { append("|h:").append(it.length).append(':').append(it) }
        tags.forEach { append("|t:").append(it.length).append(':').append(it) }
        chapters.forEach { append("|c:").append(it.startSeconds).append(':').append(it.label.length).append(':').append(it.label) }
        keyPoints.forEach { append("|k:").append(it.length).append(':').append(it) }
        append("|category:").append(categoryId).append("|language:").append(language)
        append("|kids:").append(madeForKids).append("|thumbnail:").append(thumbnailPath.orEmpty())
    }
    return java.security.MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
