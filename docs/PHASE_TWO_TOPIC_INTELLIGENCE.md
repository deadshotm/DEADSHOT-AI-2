# Phase Two — Predictive Content Intelligence Foundation

Status: scoring foundation implemented; live provider ingestion and on-device validation remain pending.

## Implemented in this branch

- `TopicOpportunityScorer` provides deterministic, explainable topic ranking.
- Inputs are explicit sourced signals, each with a 0–100 score, 0–1 confidence, observation timestamp and source reference.
- Required dimensions: audience fit, trend momentum, search demand, competitor gap, evergreen value, production feasibility and evidence quality.
- Duplicate dimensions, invalid ranges, missing provenance, invalid timestamps and future-dated signals are rejected.
- Missing dimensions fail closed as `INSUFFICIENT_EVIDENCE`; they are not silently filled with guessed values.
- Signal freshness uses a dimension-specific half-life. Trend momentum decays faster than evergreen value.
- Ranking is deterministic and places evidence-insufficient candidates after supported candidates.
- Unit tests cover complete inputs, missing evidence, duplicate dimensions, invalid values, stale signals and stable ranking.

## Scoring contract

| Dimension | Weight | Freshness half-life |
|---|---:|---:|
| Audience fit | 20% | 90 days |
| Trend momentum | 22% | 7 days |
| Search demand | 15% | 21 days |
| Competitor gap | 14% | 30 days |
| Evergreen value | 10% | 180 days |
| Production feasibility | 9% | 60 days |
| Evidence quality | 10% | 30 days |

The score is a prioritization aid, not a forecast of views, revenue or virality. The confidence value must be shown alongside the score. A high score with insufficient confidence must never be presented as a strong recommendation.

## Next implementation gates

1. Add provider adapters for permitted trend/search signals and competitor public-channel/video metadata. Store provider, exact query, retrieval time, URL or resource ID and raw-response digest.
2. Normalize provider signals into the scoring contract; do not let an LLM invent numerical inputs.
3. Add competitor overlap/gap analysis with transparent sample size and date range.
4. Persist topic snapshots and score history so trend changes can be compared over time.
5. Add owner controls for excluded channels, regions, language, date windows and topic categories.
6. Run provider contract tests and validate quota/rate-limit handling before enabling unattended monitoring.

## Release boundary

This commit does not claim live trend detection, competitor monitoring, YouTube Analytics access or predictive accuracy. Those require provider adapters, authorized credentials where applicable, integration tests and target-device validation.
