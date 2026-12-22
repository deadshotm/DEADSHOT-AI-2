package com.deadshot.ai.core.skills

/**
 * Maps Chat slash commands to backend skill requests. Commands are aliases for
 * the existing Master Brain + registered skill/workflow system, not separate UI screens.
 */
data class ChatSlashCommand(
    val command: String,
    val argument: String,
    val modelPrompt: String,
    val startsCreatorWorkflow: Boolean = false
)

object ChatSlashCommandRouter {
    private val commandPattern = Regex("^/([a-zA-Z][a-zA-Z0-9_-]*)(?:\\s+(.*))?$", RegexOption.DOT_MATCHES_ALL)

    fun parse(input: String): ChatSlashCommand? {
        val trimmed = input.trim()
        val match = commandPattern.matchEntire(trimmed) ?: return null
        val command = match.groupValues[1].lowercase()
        val argument = match.groupValues.getOrNull(2).orEmpty().trim()
        if (argument.isBlank() && command !in setOf("studio", "create", "help")) return null
        return when (command) {
            "studio", "create" -> ChatSlashCommand(
                command,
                argument,
                buildStudioPrompt(argument),
                startsCreatorWorkflow = true
            )
            "analyze", "analysis" -> ChatSlashCommand(
                command,
                argument,
                "BACKEND SKILL REQUEST — ANALYSIS\\n" +
                    "Use the YouTube Channel & Analytics Strategist and any relevant registered research, retention, metadata and QA skills. " +
                    "Analyze the owner's request using available evidence and clearly label unavailable metrics or sources. " +
                    "For multi-step work, create a validated dependency workflow plan using only registered skills. " +
                    "Do not invent channel analytics, competitor data, views, CTR or retention figures.\\n" +
                    "OWNER REQUEST: $argument"
            )
            "intel", "intelligence" -> ChatSlashCommand(
                command,
                argument,
                "BACKEND SKILL REQUEST — CONTENT INTELLIGENCE\\n" +
                    "Use the registered research_verification, youtube_channel_analyst, topic scoring, competitor intelligence and project-memory skills as relevant. " +
                    "Research and reason from available evidence; separate verified facts, estimates and unknowns. " +
                    "For multi-step work, create a validated dependency workflow plan using only registered skills. " +
                    "Never invent live trends, competitor metrics or citations.\\n" +
                    "OWNER REQUEST: $argument"
            )
            "script" -> ChatSlashCommand(
                command,
                argument,
                "BACKEND SKILL REQUEST — DOCUMENTARY SCRIPT\\n" +
                    "Use documentary_story_architect and documentary_scriptwriter, plus research_verification when available. " +
                    "Write narration-ready, compelling and fact-conscious script content. Do not omit scriptwriting from production workflows. " +
                    "For multi-stage work, create a validated dependency workflow plan.\\n" +
                    "OWNER REQUEST: $argument"
            )
            "help" -> ChatSlashCommand(
                command, argument,
                "Explain these available chat slash commands briefly: /studio <topic>, /analyze <request>, /intel <topic>, /script <topic>. " +
                    "All commands use backend skills and the same Master Brain; no separate Studio, Analytics or Intel menu is needed."
            )
            else -> null
        }
    }

    private fun buildStudioPrompt(topic: String): String = buildString {
        appendLine("START AUTONOMOUS CONTENT WORKFLOW — DEADSHOT CREATOR STUDIO")
        appendLine("Content format: YouTube Documentary")
        appendLine("Owner-selected topic: $topic")
        appendLine("Channel ID: the_cosmic_lens")
        appendLine("Channel name: The Cosmic Lens")
        appendLine("Channel profile memory: Global English-speaking audience; general viewers and students; educational science documentaries; hybrid cinematic visual style; monetization-safe original content.")
        appendLine("Narrator profile ID: the_cosmic_lens_primary_narrator_v1")
        appendLine("Use one consistent primary narrator for the entire documentary. A second voice is rare and only for a justified expert quote, dialogue or dramatic contrast.")
        appendLine("The owner selected the topic. Do not ask routine creative questions. Select all necessary backend skills and create a dependency-ordered workflow.")
        appendLine("Preserve the full documentary script workflow: research, evidence ledger, story architecture, scriptwriting, storyboard, visual planning, kinetic typography, voice direction, sound design, timeline, editing, QA and delivery metadata.")
        appendLine("Every meaningful narration unit needs a relevant visual and purposeful motion. Never make a static-image slideshow with ordinary captions.")
        appendLine("Maximum output 2K (2560x1440); never 4K. Preview before final render. Keep final export approval and external publishing behind explicit owner approval.")
        appendLine("Use real sources and record evidence. Never invent sources, competitor metrics, licences, rendered files or completed checks.")
        appendLine("Final delivery target: documentary video, exactly three Shorts, one TXT with titles/descriptions/hashtags/references, and three or five thumbnail options. Do not claim unavailable outputs exist.")
        appendLine("Use registered backend skills and real engines only. Preserve workflow checkpoints, project history and safe recovery.")
    }.trim()
}
