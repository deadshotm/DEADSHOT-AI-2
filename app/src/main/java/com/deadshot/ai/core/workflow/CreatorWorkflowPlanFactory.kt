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
            "Build a traceable claim ledger, identify primary/authoritative source requirements, and clearly mark every fact that still needs live source verification."),
        step("story", "documentary_story_architect", topic,
            "Design a compelling evidence-faithful long-form documentary story arc, hook, chapter map and retention payoffs.", listOf("research")),
        step("script", "documentary_scriptwriter", topic,
            "Write an original narration-ready documentary script with pacing, chapter timing, pronunciation and voice direction.", listOf("research", "story")),
        step("storyboard", "cinematic_storyboard_director", topic,
            "Map every meaningful narration unit to a specific cinematic visual, shot, diagram or animation. Do not use static-image slideshow coverage.", listOf("script")),
        step("motion", "motion_graphics_typography", topic,
            "Create a scene-linked motion graphics and advanced kinetic typography plan with voice-synchronised cues.", listOf("storyboard")),
        step("voice", "voice_director", topic,
            "Generate real WAV narration files from the exact marked spoken-narration block in the completed script step. Use one consistent offline primary Android TTS voice across every chunk. Report the actual selected voice, chunk paths and SHA-256 manifest. Never claim synthesis succeeded unless valid WAV files exist.\nNARRATION_LANGUAGE: en-US", listOf("script")),
        step("sound", "sound_designer", topic,
            "Design the dialogue, music, ambience and SFX soundscape, mix targets and audio quality checks. Do not claim audio was rendered.", listOf("voice", "storyboard")),
        step("edit", "professional_video_editor", topic,
            "Create a detailed timecoded edit and 2K maximum render plan with proxy-preview checks, scene continuity and no long static-image stretches. Do not claim a video was rendered.", listOf("storyboard", "motion", "voice", "sound")),
        step("rights", "copyright_licensing_auditor", topic,
            "Create an asset provenance and licensing checklist. Mark all real asset licences as unverified until evidence is supplied.", listOf("storyboard", "sound", "edit")),
        step("packaging", "thumbnail_metadata_strategist", topic,
            "Create three or five distinct thumbnail concepts plus accurate title, description and hashtags for the long documentary and three Shorts.", listOf("script", "edit")),
        step("channel", "youtube_channel_analyst", topic,
            "Prepare a competitor and audience research plan and measurable packaging hypotheses. Do not invent analytics or trend validation.", listOf("research", "packaging")),
        step("qa", "documentary_quality_controller", topic,
            "Perform a text-level editorial review of the available research, script, storyboard, sound/edit plans and rights checklist. Clearly separate reviewed text from media checks that still require real rendered files.", listOf("research", "script", "storyboard", "sound", "edit", "rights", "packaging")),
        step("archive", "project_memory_archivist", topic,
            "Prepare a project manifest and version/archive checklist for the final package; do not claim files were saved or archived.", listOf("qa", "channel"))
    )

    private fun shortsSteps(topic: String) = listOf(
        step("research", "research_verification", topic, "Build a short-form claim ledger and identify facts requiring live verification."),
        step("script", "documentary_scriptwriter", topic, "Write a concise, high-retention, fact-conscious Shorts script.", listOf("research")),
        step("visuals", "cinematic_storyboard_director", topic, "Map every spoken beat to a matching vertical visual or animation.", listOf("script")),
        step("voice", "voice_director", topic, "Generate real WAV narration files from the exact marked script block, using one consistent offline primary voice. Report actual files and hashes.\nNARRATION_LANGUAGE: en-US", listOf("script")),
        step("motion", "motion_graphics_typography", topic, "Plan vertical kinetic typography and voice-synchronised motion.", listOf("visuals")),
        step("sound", "sound_designer", topic, "Plan clear narration, music, ambience and SFX.", listOf("voice", "visuals")),
        step("edit", "professional_video_editor", topic, "Create a vertical edit plan and technical preview checklist; do not claim a render.", listOf("visuals", "motion", "sound")),
        step("rights", "copyright_licensing_auditor", topic, "List asset rights and mark unverified licences.", listOf("visuals", "sound")),
        step("metadata", "thumbnail_metadata_strategist", topic, "Prepare accurate Short title, description, hashtags and thumbnail concepts.", listOf("script", "edit")),
        step("qa", "documentary_quality_controller", topic, "Review script/edit plan and list all checks that require a real rendered Short.", listOf("research", "script", "edit", "rights", "metadata")),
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
