package com.deadshot.ai.core.workflow

import com.deadshot.ai.core.domain.ActionKind

/**
 * Safe deterministic fallback used only when Creator Studio's model response
 * omits a valid workflow plan. The Master Brain remains the normal skill selector.
 */
object CreatorWorkflowPlanFactory {
    fun create(
        workflowId: String,
        format: String,
        topic: String
    ): WorkflowPlan {
        require(workflowId.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Workflow ID is invalid." }
        require(topic.isNotBlank() && topic.length <= 300) { "A valid owner-selected topic is required." }
        val normalizedFormat = format.trim().ifBlank { "YouTube Documentary" }
        val documentary = normalizedFormat.equals("YouTube Documentary", ignoreCase = true)
        val shorts = normalizedFormat.equals("YouTube Shorts", ignoreCase = true)
        val title = "$normalizedFormat · $topic".take(160)
        val steps = when {
            documentary -> documentarySteps(topic)
            shorts -> shortsSteps(topic)
            else -> researchScriptSteps(topic)
        }
        return WorkflowPlan(workflowId, title, steps)
    }


    /**
     * Returns specialist roles required for the selected Creator Studio format
     * that are absent from a model-proposed plan. The host uses this to replace
     * incomplete plans with a deterministic pipeline before execution.
     */

    /**
     * Binds the research step to the exact topic selected by the owner in Creator
     * Studio. Model-authored topic labels are removed before the authoritative
     * owner topic is appended, preventing a plan from silently changing the query.
     */
    fun attachOwnerSelectedTopic(plan: WorkflowPlan, topic: String): WorkflowPlan {
        val normalizedTopic = topic.trim().take(180)
        require(normalizedTopic.isNotBlank()) { "Owner-selected topic is required." }
        val topicLine = "OWNER-SELECTED TOPIC: $normalizedTopic"
        return plan.copy(
            steps = plan.steps.map { step ->
                if (step.skillId != "research_verification") {
                    step
                } else {
                    val cleaned = step.instruction.lineSequence()
                        .filterNot { it.trimStart().startsWith("OWNER-SELECTED TOPIC:", ignoreCase = true) }
                        .joinToString("\n")
                        .trimEnd()
                    val prefixLimit = (3_000 - topicLine.length - 1).coerceAtLeast(1)
                    step.copy(instruction = cleaned.take(prefixLimit) + "\n" + topicLine)
                }
            }
        )
    }
    /**
     * Copies the selected channel profile into every specialist task, preserving
     * channel isolation and giving Voiceover a stable channel identity.
     */
    fun attachChannelProfile(
        plan: WorkflowPlan,
        channelId: String,
        channelName: String,
        profileMemory: String
    ): WorkflowPlan {
        val normalizedId = channelId.trim().lowercase()
        require(normalizedId.matches(Regex("[a-z0-9._-]{3,48}"))) { "Channel ID is invalid." }
        val normalizedName = channelName.replace(Regex("\\s+"), " ").trim().take(100)
        require(normalizedName.isNotBlank()) { "Channel name is required." }
        val normalizedMemory = profileMemory.replace(Regex("\\s+"), " ").trim().take(2_000)
        val channelContext = buildString {
            appendLine("CHANNEL_ID: $normalizedId")
            appendLine("CHANNEL_NAME: $normalizedName")
            append("CHANNEL_PROFILE_MEMORY: $normalizedMemory")
        }
        return plan.copy(
            steps = plan.steps.map { step ->
                val cleanInstruction = step.instruction.lineSequence()
                    .filterNot {
                        it.trimStart().startsWith("CHANNEL_ID:", ignoreCase = true) ||
                            it.trimStart().startsWith("CHANNEL_NAME:", ignoreCase = true) ||
                            it.trimStart().startsWith("CHANNEL_PROFILE_MEMORY:", ignoreCase = true)
                    }
                    .joinToString("\n")
                    .trimEnd()
                val safeBase = cleanInstruction.take((12_000 - channelContext.length - 1).coerceAtLeast(0))
                step.copy(instruction = safeBase + "\n" + channelContext)
            }
        )
    }


    fun missingRequiredSkillIds(format: String, plan: WorkflowPlan): List<String> {
        val required = when {
            format.equals("YouTube Documentary", ignoreCase = true) -> listOf(
                "research_verification",
                "documentary_story_architect",
                "documentary_scriptwriter",
                "cinematic_storyboard_director",
                "motion_graphics_typography",
                "voice_director",
                "sound_designer",
                "creator_timeline_materializer",
                "professional_video_editor",
                "copyright_licensing_auditor",
                "thumbnail_metadata_strategist",
                "youtube_channel_analyst",
                "documentary_quality_controller",
                "project_memory_archivist"
            )
            format.equals("YouTube Shorts", ignoreCase = true) -> listOf(
                "research_verification",
                "documentary_scriptwriter",
                "cinematic_storyboard_director",
                "voice_director",
                "motion_graphics_typography",
                "sound_designer",
                "creator_timeline_materializer",
                "professional_video_editor",
                "copyright_licensing_auditor",
                "thumbnail_metadata_strategist",
                "documentary_quality_controller",
                "project_memory_archivist"
            )
            else -> listOf(
                "research_verification",
                "documentary_story_architect",
                "documentary_scriptwriter",
                "documentary_quality_controller",
                "project_memory_archivist"
            )
        }
        val present = plan.steps.map { it.skillId }.toSet()
        return required.filterNot(present::contains)
    }

    private fun step(
        id: String,
        skill: String,
        topic: String,
        task: String,
        dependencies: List<String> = emptyList()
    ) = WorkflowStepSpec(
        id = id,
        skillId = skill,
        instruction = "$task\nOWNER-SELECTED TOPIC: $topic",
        dependsOn = dependencies,
        actionKind = ActionKind.CREATE_LOCAL_DRAFT
    )

    private fun documentarySteps(topic: String) = listOf(
        step("research", "research_verification", topic,
            "Persist each factual claim and its exact HTTP(S) source URL, source title, supporting excerpt and publication date in the project evidence ledger. Keep claims PENDING until an explicit reviewer records a decision; only VERIFIED ledger entries may enter timeline trust. Never mark a claim verified merely because a model generated it."),
        step("story", "documentary_story_architect", topic,
            "Design a compelling evidence-faithful long-form documentary story arc, hook, chapter map and retention payoffs.", listOf("research")),
        step("script", "documentary_scriptwriter", topic,
            "Write an original narration-ready documentary script with pacing, chapter timing, pronunciation and voice direction. Put the exact spoken narration between <<<DEADSHOT_NARRATION_START>>> and <<<DEADSHOT_NARRATION_END>>> markers.", listOf("research", "story")),
        step("storyboard", "cinematic_storyboard_director", topic,
            "Map every meaningful narration unit to a specific cinematic visual, shot, diagram or animation. Do not use static-image slideshow coverage.", listOf("script")),
        step("motion", "motion_graphics_typography", topic,
            "Create a scene-linked motion graphics and advanced kinetic typography plan with voice-synchronised cues.", listOf("storyboard")),
        step("voice", "voice_director", topic,
            "Generate real WAV narration files from the exact marked spoken-narration block in the completed script step. Use one consistent offline primary Android TTS voice across every chunk. Report the actual selected voice, chunk paths and SHA-256 manifest. Never claim synthesis succeeded unless valid WAV files exist.\nNARRATION_LANGUAGE: en-US", listOf("script")),
        step("timeline", "creator_timeline_materializer", topic,
            "Compile the exact script, storyboard and motion direction into a saved editable frame-based timeline. Match every offline narration WAV chunk to its continuous moving visual beat. Resolve imported footage/images only by trusted asset ID through the app-private asset library; verify SHA-256 and provenance. Use the Android frame provider for real decoded image/video frames. Do not open model-provided paths or invent assets, measurements, sources or rights.\nCANVAS_PROFILE: LANDSCAPE_1920X1080",
            listOf("research", "script", "storyboard", "motion", "voice")),
        step("sound", "sound_designer", topic,
            "Build the actual PCM audio mix from available WAV tracks with timeline offsets, fades and narration-aware ducking. Run peak mastering and streaming PCM analysis before AAC encoding; report measured peak/RMS/clipping/silence metrics. Never claim music/SFX assets exist unless files are present and rights are recorded. Clearly report missing sources.", listOf("voice", "storyboard")),
        step("edit", "professional_video_editor", topic,
            "Use the real timeline renderer, PCM/AAC/H.264/MP4 pipeline. Render owner-review preview first; require explicit approval before final render. Enforce the 2K ceiling, timeline hash, codec, dimensions, duration, frame rate and 48 kHz stereo QC. Do not call a plan a rendered video.", listOf("timeline", "storyboard", "motion", "voice", "sound")),
        step("rights", "copyright_licensing_auditor", topic,
            "Create an asset provenance and licensing checklist. Mark all real asset licences as unverified until evidence is supplied.", listOf("storyboard", "sound", "edit")),
        step("packaging", "thumbnail_metadata_strategist", topic,
            "Create three or five distinct thumbnail concepts plus accurate title, description and hashtags for the long documentary and three Shorts.", listOf("script", "edit")),
        step("channel", "youtube_channel_analyst", topic,
            "Prepare a competitor and audience research plan and measurable packaging hypotheses. Do not invent analytics or trend validation.", listOf("research", "packaging")),
        step("qa", "documentary_quality_controller", topic,
            "Run CreatorIndependentMediaQa against the actual documentary and all three Short MP4 files to re-open and re-probe tracks, compare checksums and export receipts, and check evidence ledger review status, asset hashes/license evidence, narration continuity, timeline beat/visual coverage, codec/dimensions/duration/frame rate, audio metrics and file integrity. Issue a QA receipt only on pass; delivery packaging must reject any video without a matching unchanged receipt. Separate passed, failed and not-run checks; never issue a final pass when required artifacts or evidence are absent.", listOf("research", "script", "storyboard", "sound", "edit", "rights", "packaging")),
        step("archive", "project_memory_archivist", topic,
            "Prepare a project manifest and version/archive checklist for the final package; do not claim files were saved or archived.", listOf("qa", "channel"))
    )

    private fun shortsSteps(topic: String) = listOf(
        step("research", "research_verification", topic, "Persist each Short claim with exact HTTP(S) source URL, source title, supporting excerpt and publication date. Keep pending until explicit review; only verified ledger claims may enter the timeline trust context."),
        step("script", "documentary_scriptwriter", topic, "Write a concise, high-retention, fact-conscious Shorts script. Put the exact spoken narration between <<<DEADSHOT_NARRATION_START>>> and <<<DEADSHOT_NARRATION_END>>> markers.", listOf("research")),
        step("visuals", "cinematic_storyboard_director", topic, "Map every spoken beat to a matching vertical visual or animation.", listOf("script")),
        step("voice", "voice_director", topic, "Generate real WAV narration files from the exact marked script block, using one consistent offline primary voice. Report actual files and hashes.\nNARRATION_LANGUAGE: en-US", listOf("script")),
        step("motion", "motion_graphics_typography", topic, "Plan vertical kinetic typography and voice-synchronised motion.", listOf("visuals")),
        step("timeline", "creator_timeline_materializer", topic, "Compile the exact Shorts narration and storyboard into an editable 1080x1920 vertical timeline. Match narration WAV chunks to continuous moving visuals. Resolve imported images/video by trusted asset ID, verify SHA-256 and rights evidence, and decode via the Android asset frame provider. Never open model-provided paths.\nCANVAS_PROFILE: VERTICAL_1080X1920", listOf("research", "script", "visuals", "motion", "voice")),
        step("sound", "sound_designer", topic, "Build the available WAV mix with timeline offsets, fades and narration ducking; apply peak mastering and PCM clipping/peak/RMS analysis before AAC. Report missing music/SFX files instead of pretending they were sourced.", listOf("voice", "visuals")),
        step("edit", "professional_video_editor", topic, "Render an actual 1080x1920 H.264/AAC owner-review preview from the saved timeline; require explicit approval before final render and run duration, frame-rate, codec and 48 kHz stereo audio QC.", listOf("timeline", "visuals", "motion", "sound")),
        step("rights", "copyright_licensing_auditor", topic, "List asset rights and mark unverified licences.", listOf("visuals", "sound")),
        step("metadata", "thumbnail_metadata_strategist", topic, "Prepare accurate Short title, description, hashtags and thumbnail concepts.", listOf("script", "edit")),
        step("qa", "documentary_quality_controller", topic, "Run CreatorIndependentMediaQa against each actual documentary/Short MP4 to re-open and re-probe its tracks, compare checksum and export receipt, and check source evidence, asset hashes/rights, narration continuity, timeline coverage and audio metrics. Issue a QA receipt only on pass; delivery packaging must reject any video without a matching unchanged QA receipt. Report pass/fail/not-run separately.", listOf("research", "script", "edit", "rights", "metadata")),
        step("archive", "project_memory_archivist", topic, "Prepare a version and delivery manifest; do not claim files were written.", listOf("qa"))
    )

    private fun researchScriptSteps(topic: String) = listOf(
        step("research", "research_verification", topic, "Create a traceable claim ledger and identify live source checks still required."),
        step("story", "documentary_story_architect", topic, "Create an evidence-faithful story outline.", listOf("research")),
        step("script", "documentary_scriptwriter", topic, "Write an original narration-ready script with pacing and voice direction.", listOf("research", "story")),
        step("qa", "documentary_quality_controller", topic, "Review the text artefacts and list all unresolved source/production checks.", listOf("research", "script")),
        step("archive", "project_memory_archivist", topic, "Prepare a project version manifest; do not claim files were saved.", listOf("qa"))
    )
}
