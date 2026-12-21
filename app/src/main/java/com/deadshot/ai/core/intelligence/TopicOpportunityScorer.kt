package com.deadshot.ai.core.intelligence

import kotlin.math.exp

enum class TopicSignalDimension(val weight: Double, val freshnessHalfLifeDays: Double) {
    AUDIENCE_FIT(0.20, 90.0), TREND_MOMENTUM(0.22, 7.0), SEARCH_DEMAND(0.15, 21.0),
    COMPETITOR_GAP(0.14, 30.0), EVERGREEN_VALUE(0.10, 180.0),
    PRODUCTION_FEASIBILITY(0.09, 60.0), EVIDENCE_QUALITY(0.10, 30.0)
}

data class TopicSignal(
    val dimension: TopicSignalDimension,
    val score: Double,
    val confidence: Double,
    val observedAtEpochMillis: Long,
    val sourceReference: String
)

data class TopicCandidate(val id: String, val title: String, val signals: List<TopicSignal>)

fun interface TopicSignalEvidenceVerifier {
    /** Resolves the reference against a trusted source/evidence store. */
    fun verifies(sourceReference: String, dimension: TopicSignalDimension): Boolean
}

enum class TopicOpportunityBand { HIGH, PROMISING, WATCH, INSUFFICIENT_EVIDENCE }

data class TopicOpportunityScore(
    val candidateId: String,
    val title: String,
    val score: Double,
    val confidence: Double,
    val band: TopicOpportunityBand,
    val missingDimensions: List<TopicSignalDimension>,
    val signalCount: Int
)

/**
 * Deterministic Phase Two topic-ranking foundation.
 * It never invents trend/search data: callers supply sourced, timestamped signals.
 * Freshness reduces confidence and the weighted score remains explainable.
 */
object TopicOpportunityScorer {
    private const val MAX_FUTURE_SKEW_MS = 300_000L
    private const val MIN_CONFIDENCE_FOR_RANKING = 0.45
    private const val HIGH_SCORE = 78.0
    private const val PROMISING_SCORE = 62.0
    private const val WATCH_SCORE = 45.0
    private const val MILLIS_PER_DAY = 86_400_000.0

    fun score(
        candidate: TopicCandidate,
        nowEpochMillis: Long,
        evidenceVerifier: TopicSignalEvidenceVerifier
    ): TopicOpportunityScore {
        require(candidate.id.matches(Regex("[A-Za-z0-9._-]{3,80}"))) { "Invalid topic candidate ID." }
        require(candidate.title.isNotBlank() && candidate.title.length <= 240) {
            "Topic title must contain 1–240 characters."
        }
        require(nowEpochMillis > 0L) { "A valid scoring timestamp is required." }

        val duplicateDimensions = candidate.signals.groupBy { it.dimension }
            .filterValues { it.size > 1 }.keys
        require(duplicateDimensions.isEmpty()) { "Duplicate topic signals: " + duplicateDimensions.joinToString() }

        candidate.signals.forEach { signal ->
            require(signal.score.isFinite() && signal.score in 0.0..100.0) {
                "Signal score must be finite and between 0 and 100."
            }
            require(signal.confidence.isFinite() && signal.confidence in 0.0..1.0) {
                "Signal confidence must be finite and between 0 and 1."
            }
            require(signal.observedAtEpochMillis > 0L &&
                signal.observedAtEpochMillis <= nowEpochMillis + MAX_FUTURE_SKEW_MS) {
                "Signal timestamp is invalid or too far in the future."
            }
            require(signal.sourceReference.isNotBlank() && signal.sourceReference.length <= 512 &&
                signal.sourceReference.none { it.isISOControl() }) {
                "Every topic signal requires a bounded, non-empty source reference."
            }
            require(runCatching {
                evidenceVerifier.verifies(signal.sourceReference, signal.dimension)
            }.getOrDefault(false)) {
                "Topic signal provenance could not be resolved: ${signal.dimension}"
            }
        }

        val byDimension = candidate.signals.associateBy { it.dimension }
        val missing = TopicSignalDimension.values().filterNot { it in byDimension }
        if (missing.isNotEmpty()) {
            return TopicOpportunityScore(candidate.id, candidate.title, 0.0, 0.0,
                TopicOpportunityBand.INSUFFICIENT_EVIDENCE, missing, candidate.signals.size)
        }

        var weightedScore = 0.0
        var weightedConfidence = 0.0
        var effectiveWeight = 0.0
        var baseWeight = 0.0
        TopicSignalDimension.values().forEach { dimension ->
            val signal = requireNotNull(byDimension[dimension])
            val ageDays = (nowEpochMillis - signal.observedAtEpochMillis).coerceAtLeast(0L)
                .toDouble() / MILLIS_PER_DAY
            val freshness = exp(-ageDays / dimension.freshnessHalfLifeDays)
            val weight = dimension.weight * freshness
            weightedScore += signal.score * weight
            weightedConfidence += signal.confidence * weight
            effectiveWeight += weight
            baseWeight += dimension.weight
        }

        val score = weightedScore / effectiveWeight
        val confidence = weightedConfidence / baseWeight
        val band = when {
            confidence < MIN_CONFIDENCE_FOR_RANKING -> TopicOpportunityBand.INSUFFICIENT_EVIDENCE
            score >= HIGH_SCORE -> TopicOpportunityBand.HIGH
            score >= PROMISING_SCORE -> TopicOpportunityBand.PROMISING
            score >= WATCH_SCORE -> TopicOpportunityBand.WATCH
            else -> TopicOpportunityBand.INSUFFICIENT_EVIDENCE
        }
        return TopicOpportunityScore(candidate.id, candidate.title, score.coerceIn(0.0, 100.0),
            confidence.coerceIn(0.0, 1.0), band, emptyList(), candidate.signals.size)
    }

    fun rank(
        candidates: List<TopicCandidate>,
        nowEpochMillis: Long,
        evidenceVerifier: TopicSignalEvidenceVerifier
    ): List<TopicOpportunityScore> =
        candidates.map { score(it, nowEpochMillis, evidenceVerifier) }
            .sortedWith(compareByDescending<TopicOpportunityScore> {
                it.band != TopicOpportunityBand.INSUFFICIENT_EVIDENCE
            }.thenByDescending { it.score }.thenByDescending { it.confidence }.thenBy { it.candidateId })
}
