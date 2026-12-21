package com.deadshot.ai.core.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicOpportunityScorerTest {
    private val now = 1_800_000_000_000L
    private val trustedEvidence = TopicSignalEvidenceVerifier { reference, _ -> reference.startsWith("owner-review:") }

    private fun candidate(id: String = "venus-topic", score: Double = 85.0,
                          confidence: Double = 0.95, ageDays: Long = 0L) =
        TopicCandidate(id, "Venus: Earth's Evil Twin", TopicSignalDimension.values().map { dimension ->
            TopicSignal(dimension, score, confidence, now - ageDays * 86_400_000L,
                "owner-review:${dimension.name.lowercase()}")
        })

    @Test fun completeFreshSignalsProduceHighOpportunity() {
        val result = TopicOpportunityScorer.score(candidate(), now, trustedEvidence)
        assertEquals(TopicOpportunityBand.HIGH, result.band)
        assertTrue(result.score > 84.9)
        assertTrue(result.confidence > 0.94)
        assertTrue(result.missingDimensions.isEmpty())
    }

    @Test fun missingSignalFailsClosed() {
        val complete = candidate()
        val result = TopicOpportunityScorer.score(complete.copy(signals = complete.signals.dropLast(1)), now, trustedEvidence)
        assertEquals(TopicOpportunityBand.INSUFFICIENT_EVIDENCE, result.band)
        assertEquals(1, result.missingDimensions.size)
        assertEquals(0.0, result.score, 0.0)
    }

    @Test(expected = IllegalArgumentException::class) fun duplicateDimensionsAreRejected() {
        val complete = candidate()
        TopicOpportunityScorer.score(complete.copy(signals = complete.signals + complete.signals.first()), now, trustedEvidence)
    }

    @Test(expected = IllegalArgumentException::class) fun outOfRangeSignalsAreRejected() {
        val complete = candidate()
        val invalid = complete.signals.toMutableList()
        invalid[0] = invalid[0].copy(score = 101.0)
        TopicOpportunityScorer.score(complete.copy(signals = invalid), now, trustedEvidence)
    }

    @Test fun staleSignalsReduceConfidence() {
        val fresh = TopicOpportunityScorer.score(candidate(), now, trustedEvidence)
        val stale = TopicOpportunityScorer.score(candidate(ageDays = 60), now, trustedEvidence)
        assertTrue(stale.confidence < fresh.confidence)
        assertTrue(stale.score.isFinite())
    }

    @Test(expected = IllegalArgumentException::class) fun unverifiableProvenanceIsRejected() {
        TopicOpportunityScorer.score(candidate(), now, TopicSignalEvidenceVerifier { _, _ -> false })
    }

    @Test fun rankingIsStableAndIncompleteCandidatesGoLast() {
        val incomplete = candidate("missing").let { it.copy(signals = it.signals.drop(2)) }
        val ranked = TopicOpportunityScorer.rank(
            listOf(incomplete, candidate("weak", 40.0), candidate("strong")), now, trustedEvidence)
        assertEquals("strong", ranked.first().candidateId)
        assertEquals("missing", ranked.last().candidateId)
    }
}
