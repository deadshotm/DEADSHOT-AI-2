package com.deadshot.ai.core.media

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties
import java.net.URI

enum class CreatorClaimReviewStatus { PENDING, VERIFIED, REJECTED, NEEDS_MORE_SOURCES }

data class CreatorResearchEvidence(
    val claimId: String,
    val claimText: String,
    val sourceTitle: String,
    val sourceUrl: String,
    val supportingExcerpt: String,
    val publishedDate: String?,
    val reviewedBy: String?,
    val reviewedAtEpochMillis: Long?,
    val status: CreatorClaimReviewStatus
)

/**
 * Durable per-project evidence ledger. A claim is trusted only after a non-empty source URL,
 * supporting excerpt and explicit reviewer identity are recorded. This is an audit gate,
 * not an automated truth detector or an assertion that a source is authoritative.
 */
class CreatorResearchEvidenceLedger(private val projectDirectory: File) {
    private val root = File(projectDirectory, "research-evidence")

    @Synchronized
    fun savePending(claimId: String, claimText: String, sourceTitle: String, sourceUrl: String, excerpt: String, publishedDate: String? = null): CreatorResearchEvidence {
        validateId(claimId)
        val normalizedClaim = claimText.trim()
        val normalizedTitle = sourceTitle.trim()
        val normalizedUrl = sourceUrl.trim()
        val normalizedExcerpt = excerpt.trim()
        val normalizedDate = publishedDate?.trim()?.takeIf { it.isNotBlank() }
        require(normalizedClaim.length in 1..4_000) { "Claim text must contain 1–4,000 characters." }
        require(normalizedTitle.length in 1..500) { "Source title must contain 1–500 characters." }
        require(isSafeHttpsSource(normalizedUrl)) {
            "Evidence source must be a valid HTTPS URL with a hostname and no embedded credentials."
        }
        require(normalizedExcerpt.length in 1..10_000) { "A supporting excerpt of at most 10,000 characters is required." }
        require(normalizedDate == null || normalizedDate.length <= 32) { "Published date is too long." }
        val record = CreatorResearchEvidence(
            claimId, normalizedClaim, normalizedTitle, normalizedUrl, normalizedExcerpt,
            normalizedDate, null, null, CreatorClaimReviewStatus.PENDING
        )
        val existingFile = File(root, "$claimId.properties")
        if (existingFile.exists()) {
            // Deterministic claim IDs make intake idempotent. Never overwrite an existing
            // reviewed record or silently replace a corrupt record with fresh model output.
            val existing = load(claimId)
            require(
                existing.claimText == normalizedClaim &&
                    existing.sourceTitle == normalizedTitle &&
                    existing.sourceUrl == normalizedUrl &&
                    existing.supportingExcerpt == normalizedExcerpt &&
                    existing.publishedDate == normalizedDate
            ) { "Claim ID already refers to different evidence; refusing to overwrite it." }
            return existing
        }
        write(record)
        return record
    }

    @Synchronized
    fun review(claimId: String, status: CreatorClaimReviewStatus, reviewer: String, reviewedAtEpochMillis: Long): CreatorResearchEvidence {
        validateId(claimId)
        require(status != CreatorClaimReviewStatus.PENDING) { "Review must choose a terminal decision." }
        require(reviewer.isNotBlank() && reviewedAtEpochMillis > 0L) { "Reviewer identity and review time are required." }
        val existing = load(claimId)
        val updated = existing.copy(reviewedBy = reviewer.trim(), reviewedAtEpochMillis = reviewedAtEpochMillis, status = status)
        write(updated)
        return updated
    }

    @Synchronized
    fun load(claimId: String): CreatorResearchEvidence {
        validateId(claimId)
        val file = File(root, "$claimId.properties")
        require(file.isFile) { "Research claim evidence does not exist." }
        val p = Properties().apply { FileInputStream(file).use { load(it) } }
        return CreatorResearchEvidence(
            p.required("claimId"), p.required("claimText"), p.required("sourceTitle"),
            p.required("sourceUrl"), p.required("supportingExcerpt"), p.getProperty("publishedDate").ifEmptyNull(),
            p.getProperty("reviewedBy").ifEmptyNull(), p.getProperty("reviewedAtEpochMillis")?.toLongOrNull(),
            CreatorClaimReviewStatus.valueOf(p.required("status"))
        )
    }

    /** Builds the only trusted evidence/rights snapshot accepted by timeline validation. */
    @Synchronized
    fun timelineTrustContext(assetLibrary: CreatorTrustedAssetLibrary): CreatorTimelineTrustContext =
        CreatorTimelineTrustContext(
            commerciallyClearedAssetIds = assetLibrary.commerciallyClearedAssetIds(),
            verifiedClaimIds = verifiedClaimIds()
        )
    /** Returns durable claim records in deterministic ID order for the owner review UI. */
    @Synchronized
    fun listRecords(): List<CreatorResearchEvidence> {
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".properties") }
            .sortedBy { it.name }
            .mapNotNull { file ->
                runCatching { load(file.name.removeSuffix(".properties")) }.getOrNull()
            }
    }

    @Synchronized
    fun verifiedClaimIds(): Set<String> {
        if (!root.isDirectory) return emptySet()
        return root.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".properties") }.mapNotNull { file ->
            try {
                val claimId = file.name.removeSuffix(".properties")
                val record = load(claimId)
                if (record.status == CreatorClaimReviewStatus.VERIFIED &&
                    !record.reviewedBy.isNullOrBlank() &&
                    record.reviewedAtEpochMillis != null && record.reviewedAtEpochMillis > 0L &&
                    isSafeHttpsSource(record.sourceUrl) &&
                    record.supportingExcerpt.isNotBlank()
                ) claimId else null
            } catch (_: Exception) { null }
        }.toSet()
    }

    private fun write(record: CreatorResearchEvidence) {
        require(root.exists() || root.mkdirs()) { "Could not create research evidence directory." }
        val p = Properties().apply {
            setProperty("claimId", record.claimId); setProperty("claimText", record.claimText)
            setProperty("sourceTitle", record.sourceTitle); setProperty("sourceUrl", record.sourceUrl)
            setProperty("supportingExcerpt", record.supportingExcerpt); setProperty("publishedDate", record.publishedDate.orEmpty())
            setProperty("reviewedBy", record.reviewedBy.orEmpty()); setProperty("reviewedAtEpochMillis", record.reviewedAtEpochMillis?.toString().orEmpty())
            setProperty("status", record.status.name)
        }
        val temp = File(root, "${record.claimId}.part")
        FileOutputStream(temp).use { p.store(it, "DEADSHOT research evidence"); it.fd.sync() }
        val target = File(root, "${record.claimId}.properties")
        if (!temp.renameTo(target)) { temp.delete(); throw IllegalStateException("Could not commit research evidence record.") }
    }

    private fun isSafeHttpsSource(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        val host = uri.host
        uri.scheme.equals("https", ignoreCase = true) &&
            !host.isNullOrBlank() &&
            uri.userInfo == null &&
            host.length <= 253 &&
            raw.length <= 2_048
    }.getOrDefault(false)

    private fun validateId(id: String) { require(ID.matches(id)) { "Claim ID must be a safe 1-64 character identifier." } }
    private fun Properties.required(key: String): String = getProperty(key)?.takeIf { it.isNotBlank() } ?: error("Evidence field '$key' is missing.")
    private fun String?.ifEmptyNull(): String? = this?.ifBlank { null }
    private companion object { val ID = Regex("^[A-Za-z0-9_-]{1,64}$") }
}
