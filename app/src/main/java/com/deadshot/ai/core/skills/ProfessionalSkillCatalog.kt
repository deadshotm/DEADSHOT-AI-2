package com.deadshot.ai.core.skills

/**
 * Backend-only specialist contracts. Runtime readiness distinguishes bounded
 * text/planning adapters from the narrow live scholarly metadata connector;
 * neither status implies a complete production media engine.
 */
enum class SkillReadiness {
    SPECIFIED_ONLY, MODEL_ASSISTED_TEXT_ONLY, ENGINE_INTEGRATION_IN_PROGRESS,
    INTEGRATED_NOT_DEVICE_VERIFIED, VERIFIED_ON_TARGET_DEVICE, DISABLED
}

data class SkillQualityGate(val id: String, val description: String, val required: Boolean = true)

data class ProfessionalSkillProfile(
    val id: String,
    val displayName: String,
    val mission: String,
    val requiredEngines: List<String>,
    val expectedOutputs: List<String>,
    val qualityGates: List<SkillQualityGate>,
    val readiness: SkillReadiness = SkillReadiness.SPECIFIED_ONLY
)

enum class SkillGateVerdict { PASS, FAIL, NEEDS_REVIEW }
data class SkillGateEvidence(
    val gateId: String,
    val verdict: SkillGateVerdict,
    val evidenceReference: String,
    val note: String = ""
)

enum class SkillQualityStatus { PASSED, NEEDS_REVIEW, BLOCKED }
data class SkillQualityReport(
    val status: SkillQualityStatus,
    val passedGateIds: List<String>,
    val failedGateIds: List<String>,
    val missingRequiredGateIds: List<String>,
    val reviewItems: List<String>,
    val invalidEvidenceIds: List<String>
) {
    val mayProceed: Boolean get() = status == SkillQualityStatus.PASSED
}

/**
 * The host must verify that a reference resolves to a real, trusted record
 * associated with this gate. A model-provided string or a familiar URI scheme
 * is never sufficient by itself.
 */
fun interface SkillEvidenceVerifier {
    fun verifies(reference: String, gateId: String): Boolean
}

/**
 * A self-rating or an unreferenced PASS is not evidence. Passing evidence must
 * point to a reproducible test, source, artifact, checksum, licence or owner review,
 * and the host evidence store must independently resolve that reference.
 * Unknown, duplicate, missing-required and failed checks fail closed.
 */
object SkillQualityEvaluator {
    private val acceptedSchemes = setOf(
        "test", "source", "artifact", "sha256", "owner-review",
        "media-probe", "license", "ci"
    )

    private fun hasEvidence(reference: String): Boolean {
        val colon = reference.indexOf(':')
        return colon > 0 &&
            colon < reference.lastIndex &&
            reference.substring(0, colon) in acceptedSchemes
    }

    fun evaluate(
        profile: ProfessionalSkillProfile,
        evidence: List<SkillGateEvidence>,
        verifier: SkillEvidenceVerifier
    ): SkillQualityReport {
        val gateIds = profile.qualityGates.map { it.id }.toSet()
        val grouped = evidence.groupBy { it.gateId }
        val unknown = grouped.keys.filter { it !in gateIds }.sorted()
        val duplicates = grouped.filterValues { it.size != 1 }.keys.sorted()
        val missingRequired = profile.qualityGates
            .filter { it.required && it.id !in grouped }.map { it.id }.sorted()
        val missingReview = profile.qualityGates
            .filter { !it.required && it.id !in grouped }
            .map { "Optional gate not evidenced: " + it.id }
        val failed = evidence.filter { it.verdict == SkillGateVerdict.FAIL }
            .map { it.gateId }.distinct().sorted()
        val review = evidence.filter { it.verdict == SkillGateVerdict.NEEDS_REVIEW }
            .map { "Manual review required: " + it.gateId }.distinct().sorted()
        val invalidPass = evidence.filter {
            it.verdict == SkillGateVerdict.PASS &&
                (!hasEvidence(it.evidenceReference) ||
                    !runCatching { verifier.verifies(it.evidenceReference, it.gateId) }.getOrDefault(false))
        }.map { it.gateId }.distinct().sorted()
        val invalidEvidence = (unknown + duplicates + invalidPass).distinct().sorted()
        val passed = evidence.filter {
            it.verdict == SkillGateVerdict.PASS &&
                hasEvidence(it.evidenceReference) &&
                runCatching { verifier.verifies(it.evidenceReference, it.gateId) }.getOrDefault(false)
        }.map { it.gateId }.distinct().sorted()

        val blocked = unknown.isNotEmpty() || duplicates.isNotEmpty() ||
            missingRequired.isNotEmpty() || failed.isNotEmpty()
        val status = when {
            blocked -> SkillQualityStatus.BLOCKED
            missingReview.isNotEmpty() || review.isNotEmpty() || invalidPass.isNotEmpty() ->
                SkillQualityStatus.NEEDS_REVIEW
            passed.size == profile.qualityGates.size -> SkillQualityStatus.PASSED
            else -> SkillQualityStatus.BLOCKED
        }
        return SkillQualityReport(
            status, passed, failed, missingRequired,
            missingReview + review, invalidEvidence
        )
    }
}

/** Single source of truth for backend specialist roles and their release gates. */
object ProfessionalSkillCatalog {
    private fun g(id: String, description: String, required: Boolean = true) =
        SkillQualityGate(id, description, required)

    private val profiles = listOf(
        ProfessionalSkillProfile(
            "research_verification", "Scholarly Research & Evidence Intake",
            "Retrieve Crossref and Europe PMC metadata/abstracts, attach exact source excerpts to provisional claims, and keep every claim pending until owner review. This is not general-web search or automatic truth verification.",
            listOf("crossref_search", "europe_pmc_search", "exact_abstract_excerpt_validation", "pending_evidence_ledger"),
            listOf("source metadata ledger", "pending claim evidence map", "owner-review queue"),
            listOf(
                g("claim_coverage", "Every material claim maps to a claim-ledger entry."),
                g("source_scope", "Only retrieved Crossref and Europe PMC records are represented as live sources."),
                g("owner_review", "No claim is verified until an explicit owner review is recorded."),
                g("date_context", "Provider publication year is retained when available."),
                g("uncertainty", "Disputed or weak claims are labelled, not overstated."),
                g("source_integrity", "No invented sources, quotations, URLs or metadata.")
            )
        ),
        ProfessionalSkillProfile(
            "documentary_story_architect", "Documentary Story Architect",
            "Shape verified research into a coherent, compelling story without distorting evidence.",
            listOf("research_verification", "story_structure_planner", "retention_analyser"),
            listOf("story arc", "chapter map", "hook and payoff map"),
            listOf(
                g("central_question", "The audience promise and central question are clear."),
                g("story_arc", "Opening, escalation, discovery and resolution form a coherent arc."),
                g("evidence_fidelity", "Narrative tension does not exaggerate evidence."),
                g("retention_beats", "Each chapter offers a reason to continue and a payoff."),
                g("redundancy", "Filler, duplicate facts and empty transitions are removed.")
            ),
            readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY
        ),
        ProfessionalSkillProfile(
            "documentary_scriptwriter", "Professional Documentary Scriptwriter",
            "Write original, narration-ready scripts with accurate claims, pacing and emotional direction.",
            listOf("script_composer", "claim_evidence_ledger", "pronunciation_dictionary", "retention_analyser"),
            listOf("narration script", "chapter timings", "pronunciation and voice notes"),
            listOf(
                g("spoken_naturalness", "Lines sound natural when read aloud."),
                g("fact_traceability", "Material claims map to verified research."),
                g("truthful_hook", "The opening creates curiosity without deceptive clickbait."),
                g("pacing", "Sentence density and pauses fit the requested duration."),
                g("voice_direction", "Emotion, emphasis and pronunciation are specified."),
                g("originality", "The script is not copied from competing channels.")
            ),
            readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY
        ),
        ProfessionalSkillProfile(
            "cinematic_storyboard_director", "Cinematic Storyboard & Visual Director",
            "Translate every meaningful narration unit into a purposeful, matched visual sequence.",
            listOf("scene_planner", "asset_library", "visual_prompt_builder", "continuity_tracker"),
            listOf("shot list", "scene prompts", "visual continuity notes"),
            listOf(
                g("visual_coverage", "Each meaningful narration unit has a visual treatment."),
                g("semantic_match", "Visuals illustrate the precise information being narrated."),
                g("shot_variety", "Scale, camera motion, diagrams and environments vary meaningfully."),
                g("continuity", "Objects, setting, lighting and visual identity remain consistent."),
                g("motion_requirement", "Static imagery does not replace planned cinematic motion.")
            )
        ),
        ProfessionalSkillProfile(
            "motion_graphics_typography", "Motion Graphics & Kinetic Typography",
            "Produce voice-synchronised, legible and information-rich motion graphics.",
            listOf("motion_graphics_renderer", "typography_layout", "audio_timecode_mapper"),
            listOf("animation cues", "kinetic typography plan", "graphic compositions"),
            listOf(
                g("voice_sync", "Typography and graphic emphasis align to spoken phrases."),
                g("hierarchy", "Typography uses clear hierarchy, contrast and safe areas."),
                g("legibility", "Text remains readable at phone size during motion."),
                g("meaningful_motion", "Movement communicates structure or meaning."),
                g("style_originality", "The channel has its own style rather than copying competitors.")
            )
        ),
        ProfessionalSkillProfile(
            "voice_director", "Voice Director & Narration Producer",
            "Maintain a believable narration performance and one consistent primary voice.",
            listOf("tts_engine", "offline_asr", "voice_profile_store", "audio_analyser"),
            listOf("voice direction sheet", "pronunciation corrections", "narration stems"),
            listOf(
                g("voice_consistency", "One primary narrator identity is used throughout."),
                g("pronunciation", "Names, scientific terms and numbers are verified."),
                g("prosody", "Pacing, pauses and emotion fit the story."),
                g("intelligibility", "Speech is clear and free of obvious synthesis artefacts."),
                g("secondary_voice", "A second voice is used only for a justified quote or contrast.")
            )
        ),
        ProfessionalSkillProfile(
            "sound_designer", "Narration Audio Mixer (Sound Design Foundation)",
            "Build and verify a narration-only PCM mix from real WAV chunks, with timeline offsets, fades, peak mastering and measured RMS/clipping. Licensed music, ambience, SFX sourcing, LUFS mastering and noise repair are not yet implemented.",
            listOf("pcm_wav_mixer", "narration_peak_master", "streaming_pcm_audio_analyzer"),
            listOf("narration master WAV", "measured peak/RMS/clipping report"),
            listOf(
                g("narration_integrity", "Every narration chunk is present, ordered and hash-verified."),
                g("mix_balance", "Narration tracks use validated offsets and fades."),
                g("peak_safety", "Peak and clipped-sample measurements are within configured limits."),
                g("measurement_integrity", "Audio metrics are calculated from PCM samples, not inferred from filenames."),
                g("missing_assets", "Missing music, ambience or SFX are reported, never invented.")
            )
        ),
        ProfessionalSkillProfile(
            "professional_video_editor", "Professional Video Editor",
            "Render a sentence-level animated timeline to an owner-review H.264/AAC MP4 preview, then produce a separately approved final MP4 with independent media QA. External footage/asset matching and cinematic stock sourcing remain limited.",
            listOf("timeline_engine", "android_media_codec_encoder", "mp4_muxer", "independent_media_probe", "preview_approval_gate"),
            listOf("editable frame timeline", "owner-review MP4 preview", "approved 2K final MP4", "independent codec/dimension/audio QA receipt"),
            listOf(
                g("timeline_complete", "Every narration beat maps to a supported timeline clip."),
                g("narration_sync", "Narration WAV chunks are aligned to frame-based beat timings."),
                g("visual_coverage", "Every narration beat has a supported moving visual treatment; static-image slideshow coverage is not accepted."),
                g("preview_approval", "The exact preview and timeline hashes are approved by the owner before final export."),
                g("export_profile", "Output remains within the 2K ceiling and matches the export receipt."),
                g("media_integrity", "The committed MP4 is reopened and independently checked for H.264/AAC tracks, dimensions, duration, frame rate and audio metrics.")
            )
        ),
        ProfessionalSkillProfile(
            "creator_timeline_materializer", "Creator Timeline Materializer",
            "Convert the exact approved narration and cinematic storyboard into an editable frame-accurate timeline saved to encrypted local project storage.",
            listOf("offline_narration_manifest", "scene_plan_compiler", "timeline_validator", "encrypted_timeline_store"),
            listOf("editable scene timeline", "narration-to-visual coverage map", "preview readiness report"),
            listOf(
                g("voice_coverage", "Every generated narration WAV chunk maps to a continuous timeline beat."),
                g("visual_coverage", "Every narration beat has a supported moving visual treatment."),
                g("storyboard_alignment", "Scene treatments and visible copy are grounded in the approved storyboard and spoken script."),
                g("evidence_boundary", "No claim or licence is self-certified; missing verified evidence remains a final-export hold."),
                g("project_persistence", "The timeline is encoded, saved and reloaded from encrypted app-private storage.")
            )
        ),
        ProfessionalSkillProfile(
            "thumbnail_metadata_strategist", "Thumbnail, Title & Metadata Strategist",
            "Create accurate, distinctive packaging informed by audience and competitor evidence.",
            listOf("competitor_research", "thumbnail_generator", "metadata_research", "channel_style_profile"),
            listOf("thumbnail options", "title options", "description", "hashtags", "references"),
            listOf(
                g("promise_alignment", "Thumbnail and title truthfully represent the video."),
                g("mobile_legibility", "The focal point remains legible on small screens."),
                g("distinctiveness", "Concepts are recognisable and not copies of competitors."),
                g("metadata_accuracy", "Description, hashtags and references match the final content."),
                g("policy_safety", "No misleading or unsupported claims are used."),
                g("alternatives", "At least three meaningful thumbnail directions are offered.")
            )
        ),
        ProfessionalSkillProfile(
            "copyright_licensing_auditor", "Copyright & Asset Licensing Auditor",
            "Track provenance, licence terms and attribution for every external asset.",
            listOf("asset_provenance_store", "license_policy_checker", "manifest_signer"),
            listOf("asset register", "attribution list", "licence exception report"),
            listOf(
                g("asset_inventory", "Each image, video, audio and font has provenance metadata."),
                g("licence_scope", "Licence permits the intended commercial use and edits."),
                g("attribution", "Required credits and notices are retained."),
                g("unknown_rights", "Unknown or incompatible rights block release."),
                g("manifest_integrity", "The delivered asset manifest is complete and hash-verified.")
            )
        ),
        ProfessionalSkillProfile(
            "documentary_quality_controller", "Independent Documentary QA & Fact Auditor",
            "Challenge editorial and technical output and block release when checks fail.",
            listOf("claim_evidence_ledger", "media_probe", "audio_loudness_meter", "visual_coverage_analyser", "regression_suite"),
            listOf("editorial QA report", "technical QC report", "release decision"),
            listOf(
                g("fact_review", "High-impact claims are checked against source evidence."),
                g("script_picture_match", "Narration, subtitles, visuals and final cut agree."),
                g("visual_qc", "Missing, repeated, corrupted or black scenes are detected."),
                g("audio_qc", "Clipping, silence, sync drift and intelligibility are checked."),
                g("copyright_qc", "Asset provenance and licences pass release checks."),
                g("export_qc", "Final file opens, decodes and meets export settings."),
                g("independent_check", "Verification is deterministic or separately reviewed.")
            )
        ),
        ProfessionalSkillProfile(
            "youtube_channel_analyst", "YouTube Channel & Analytics Strategist",
            "Use channel and competitor evidence to improve topics, retention and packaging.",
            listOf("youtube_analytics_connector", "competitor_monitor", "topic_scorer", "experiment_tracker"),
            listOf("topic scorecard", "competitor report", "analytics insights", "test backlog"),
            listOf(
                g("data_provenance", "Metrics include source, period and denominator."),
                g("fair_comparison", "Comparisons account for format and channel scale."),
                g("testable_hypothesis", "Each recommendation has a measurable hypothesis."),
                g("no_fabrication", "Unavailable analytics are never invented."),
                g("learning_loop", "Experiment results inform later decisions.")
            )
        ),
        ProfessionalSkillProfile(
            "project_memory_archivist", "Project Memory & Version Archivist",
            "Preserve approved decisions, files, versions and reversible history.",
            listOf("encrypted_memory_store", "project_database", "artifact_hash_store", "backup_restore"),
            listOf("project history", "version log", "restore point", "deletion audit"),
            listOf(
                g("owner_control", "Owner can inspect, export, archive, restore and delete."),
                g("version_integrity", "Versions are immutable, linked and hash-verifiable."),
                g("restore_test", "Restore operations are tested."),
                g("privacy", "Sensitive content follows local encryption and data policy."),
                g("permanent_delete", "Permanent delete is explicit and distinct from archive.")
            )
        ),
        ProfessionalSkillProfile(
            "workflow_orchestrator", "Production Workflow Orchestrator",
            "Coordinate specialist jobs with dependencies, checkpoints and safe recovery.",
            listOf("task_dag_engine", "job_queue", "checkpoint_store", "retry_policy", "approval_controller"),
            listOf("execution plan", "job states", "recovery log", "approval request"),
            listOf(
                g("dependency_order", "Jobs wait for declared prerequisites."),
                g("idempotency", "Retries do not duplicate external side effects."),
                g("checkpointing", "Long jobs resume from verified checkpoints."),
                g("bounded_retries", "Retries are finite and stop on unrecoverable errors."),
                g("approval_boundary", "Sensitive and irreversible actions pause for approval."),
                g("auditability", "Inputs, outputs, decisions and tool versions are logged.")
            )
        ),
        ProfessionalSkillProfile(
            "android_device_operator", "Android Device Operator",
            "Perform permitted no-root device actions with visible state and owner control.",
            listOf("android_accessibility_adapter", "media_projection_adapter", "permission_state_reader", "device_action_audit"),
            listOf("action plan", "permission explanation", "execution result", "audit record"),
            listOf(
                g("permission_scope", "Only owner-granted permissions are used."),
                g("screen_state", "Screen observations are current and permission-bound."),
                g("sensitive_approval", "Sensitive and destructive actions require approval."),
                g("safe_recovery", "Failed actions stop without uncontrolled retries."),
                g("device_validation", "Capabilities are tested against the actual device and OS.")
            )
        )
    )

    fun all(): List<ProfessionalSkillProfile> = profiles.toList()

    /**
     * Runtime status for the currently wired adapters:
     * - research_verification has a live Crossref/Europe PMC metadata connector,
     *   but still lacks general-web research and independent claim verification.
     * - voice_director has a real offline Android platform TTS WAV-generation adapter,
     *   but the installed voice and audio quality still require target-device verification.
     * - creator_timeline_materializer saves an editable, narration-synchronised
     *   scene timeline, but does not verify external claims or clear asset rights.
     * - professional_video_editor renders a hash-verified 960p H.264/AAC review MP4;
     *   final export still needs explicit owner approval and trusted claim/rights records.
     * - sound_designer creates a hash-verified stereo PCM narration master with the
     *   local mixer; licensed music/ambience/SFX sourcing and mastering remain incomplete.
     * - the remaining specialist roles have bounded model-assisted text/planning
     *   adapters only; their full production engines are not integrated.
     */
    fun runtimeProfiles(): List<ProfessionalSkillProfile> = profiles.map { profile ->
        when (profile.id) {
            "research_verification", "voice_director", "creator_timeline_materializer", "professional_video_editor" ->
                profile.copy(readiness = SkillReadiness.INTEGRATED_NOT_DEVICE_VERIFIED)
            "sound_designer" ->
                profile.copy(readiness = SkillReadiness.ENGINE_INTEGRATION_IN_PROGRESS)
            else -> profile.copy(readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY)
        }
    }

    fun find(id: String): ProfessionalSkillProfile? = profiles.firstOrNull { it.id == id }
    fun ids(): List<String> = profiles.map { it.id }
}
