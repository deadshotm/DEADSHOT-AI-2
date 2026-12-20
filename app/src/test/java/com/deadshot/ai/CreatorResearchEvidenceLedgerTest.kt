package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorClaimReviewStatus
import com.deadshot.ai.core.media.CreatorResearchEvidenceLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CreatorResearchEvidenceLedgerTest {
    @Test
    fun pendingEvidenceIsNotTrustedUntilExplicitReview() {
        val root = Files.createTempDirectory("deadshot-evidence").toFile()
        try {
            val ledger = CreatorResearchEvidenceLedger(root)
            val pending = ledger.savePending(
                claimId = "claim_venus_001",
                claimText = "Venus has a dense carbon-dioxide atmosphere.",
                sourceTitle = "Venus Fact Sheet",
                sourceUrl = "https://example.org/venus",
                excerpt = "The atmosphere is composed primarily of carbon dioxide."
            )

            assertEquals(CreatorClaimReviewStatus.PENDING, pending.status)
            assertFalse(ledger.verifiedClaimIds().contains("claim_venus_001"))

            val reviewed = ledger.review(
                claimId = "claim_venus_001",
                status = CreatorClaimReviewStatus.VERIFIED,
                reviewer = "owner",
                reviewedAtEpochMillis = 1_800_000_000_000L
            )

            assertEquals("owner", reviewed.reviewedBy)
            assertTrue(ledger.verifiedClaimIds().contains("claim_venus_001"))
            assertEquals(reviewed, ledger.load("claim_venus_001"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectedEvidenceNeverEntersVerifiedClaimSet() {
        val root = Files.createTempDirectory("deadshot-evidence").toFile()
        try {
            val ledger = CreatorResearchEvidenceLedger(root)
            ledger.savePending(
                "claim_rejected",
                "Unsubstantiated claim",
                "Weak source",
                "https://example.org/weak",
                "A source excerpt that does not support the claim."
            )
            ledger.review("claim_rejected", CreatorClaimReviewStatus.REJECTED, "owner", 1_800_000_000_000L)

            assertEquals(CreatorClaimReviewStatus.REJECTED, ledger.load("claim_rejected").status)
            assertFalse(ledger.verifiedClaimIds().contains("claim_rejected"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unsafeClaimIdentifiersAndNonHttpSourcesAreRejected() {
        val root = Files.createTempDirectory("deadshot-evidence").toFile()
        try {
            val ledger = CreatorResearchEvidenceLedger(root)
            assertTrue(runCatching {
                ledger.savePending("../escape", "Claim", "Source", "https://example.org", "Excerpt")
            }.isFailure)
            assertTrue(runCatching {
                ledger.savePending("claim_bad_url", "Claim", "Source", "javascript:alert(1)", "Excerpt")
            }.isFailure)
            assertTrue(runCatching {
                ledger.savePending("claim_http", "Claim", "Source", "http://example.org/source", "Excerpt")
            }.isFailure)
            assertTrue(runCatching {
                ledger.savePending("claim_userinfo", "Claim", "Source", "https://user:pass@example.org/source", "Excerpt")
            }.isFailure)
            assertTrue(runCatching {
                ledger.savePending("claim_no_host", "Claim", "Source", "https:///missing-host", "Excerpt")
            }.isFailure)
            assertTrue(runCatching {
                ledger.savePending("claim_long", "x".repeat(4_001), "Source", "https://example.org/source", "Excerpt")
            }.isFailure)
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun repeatedPendingSaveIsIdempotentAndPreservesOwnerReview() {
        val root = Files.createTempDirectory("deadshot-evidence").toFile()
        try {
            val ledger = CreatorResearchEvidenceLedger(root)
            val first = ledger.savePending(
                "claim_idempotent",
                "Venus has a dense carbon-dioxide atmosphere.",
                "Venus Fact Sheet",
                "https://example.org/venus",
                "The atmosphere is composed primarily of carbon dioxide."
            )
            val reviewed = ledger.review(
                first.claimId,
                CreatorClaimReviewStatus.VERIFIED,
                "owner",
                1_800_000_000_000L
            )
            val repeated = ledger.savePending(
                "claim_idempotent",
                "Venus has a dense carbon-dioxide atmosphere.",
                "Venus Fact Sheet",
                "https://example.org/venus",
                "The atmosphere is composed primarily of carbon dioxide."
            )
            assertEquals(reviewed, repeated)
            assertEquals(CreatorClaimReviewStatus.VERIFIED, ledger.load("claim_idempotent").status)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun corruptExistingEvidenceIsNeverOverwrittenByRepeatedIntake() {
        val root = Files.createTempDirectory("deadshot-evidence").toFile()
        try {
            val ledger = CreatorResearchEvidenceLedger(root)
            ledger.savePending(
                "claim_corrupt",
                "Original claim",
                "Source",
                "https://example.org/source",
                "A sufficiently long source excerpt for this claim."
            )
            val file = File(root, "research-evidence/claim_corrupt.properties")
            file.writeText("corrupt-record", Charsets.UTF_8)
            assertTrue(runCatching {
                ledger.savePending(
                    "claim_corrupt",
                    "Replacement claim",
                    "Other source",
                    "https://example.org/other",
                    "A different sufficiently long source excerpt."
                )
            }.isFailure)
            assertEquals("corrupt-record", file.readText(Charsets.UTF_8))
        } finally {
            root.deleteRecursively()
        }
    }

}
