package com.deadshot.ai.core.research

import com.deadshot.ai.core.media.CreatorResearchEvidence
import com.deadshot.ai.core.media.CreatorResearchEvidenceLedger
import org.json.JSONObject
import java.security.MessageDigest

data class CreatorEvidenceIntakeResult(
    val records: List<CreatorResearchEvidence>,
    val rejectedClaims: Int
)

/**
 * Converts model-proposed claims into PENDING evidence only.
 *
 * The model may select a source by its 1-based index and quote an excerpt, but
 * the host attaches title/URL/date from the retrieved provider record and checks
 * that the excerpt is an exact substring of the retrieved abstract. No model
 * response can mark a claim VERIFIED.
 */
class CreatorResearchEvidenceIntake(
    private val ledger: CreatorResearchEvidenceLedger
) {
    fun savePending(report: PublicResearchReport, payload: JSONObject): CreatorEvidenceIntakeResult {
        val claims = payload.optJSONArray("claims") ?: return CreatorEvidenceIntakeResult(emptyList(), 0)
        val saved = mutableListOf<CreatorResearchEvidence>()
        var rejected = 0
        val limit = minOf(claims.length(), MAX_CLAIMS)
        for (index in 0 until limit) {
            val item = claims.optJSONObject(index)
            if (item == null) {
                rejected++
                continue
            }
            val claimText = item.optString("claimText").trim()
            val excerpt = item.optString("supportingExcerpt").trim()
            val sourceIndexValue = item.opt("sourceIndex")
            val sourceIndex = (sourceIndexValue as? Number)?.toInt() ?: -1
            if (claimText.length !in 1..MAX_CLAIM_CHARS ||
                excerpt.length !in MIN_EXCERPT_CHARS..MAX_EXCERPT_CHARS ||
                sourceIndex !in 1..report.sources.size
            ) {
                rejected++
                continue
            }
            val source = report.sources[sourceIndex - 1]
            if (source.title.isBlank() || source.url.isBlank() ||
                source.abstractText.isBlank() || !source.abstractText.contains(excerpt)
            ) {
                rejected++
                continue
            }
            val claimId = "clm_" + sha256(
                source.url + "\n" + claimText + "\n" + excerpt
            ).take(24)
            val existing = runCatching { ledger.load(claimId) }.getOrNull()
            if (existing != null) {
                saved += existing
                continue
            }
            val record = runCatching {
                ledger.savePending(
                    claimId = claimId,
                    claimText = claimText,
                    sourceTitle = source.title,
                    sourceUrl = source.url,
                    excerpt = excerpt,
                    publishedDate = source.year.takeIf { it.isNotBlank() }
                )
            }.getOrNull()
            if (record == null) rejected++ else saved += record
        }
        rejected += (claims.length() - limit).coerceAtLeast(0)
        return CreatorEvidenceIntakeResult(saved.distinctBy { it.claimId }, rejected)
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_CLAIMS = 32
        const val MAX_CLAIM_CHARS = 4_000
        const val MIN_EXCERPT_CHARS = 25
        const val MAX_EXCERPT_CHARS = 700
    }
}
