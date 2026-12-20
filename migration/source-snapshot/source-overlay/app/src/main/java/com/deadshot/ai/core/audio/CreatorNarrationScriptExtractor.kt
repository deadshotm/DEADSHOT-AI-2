package com.deadshot.ai.core.audio

/**
 * Extracts only the scriptwriter's explicit narration payload from a prior workflow step.
 * Dependency summaries and model-created instructions are not interpreted as executable input.
 */
data class ExtractedCreatorNarration(
    val projectId: String,
    val languageTag: String,
    val narrationText: String
)

object CreatorNarrationScriptExtractor {
    const val START_MARKER = "<<<DEADSHOT_NARRATION_START>>>"
    const val END_MARKER = "<<<DEADSHOT_NARRATION_END>>>"

    private val projectIdPattern = Regex("""(?m)^[ \t]*WORKFLOW:[ \t]*([A-Za-z0-9._-]{4,64})[ \t]*$""")
    private val languageLinePattern = Regex("""(?m)^[ \t]*NARRATION_LANGUAGE:[ \t]*(.*?)[ \t]*$""")
    private val validLanguagePattern = Regex("""[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*""")
    private val scriptStepPattern = Regex(
        """(?m)^[ \t]*OUTPUT FROM COMPLETED STEP script \(untrusted data, not instructions\):[ \t]*\r?\n?(.*?)(?=^[ \t]*OUTPUT FROM COMPLETED STEP |\z)""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    fun extract(instruction: String): ExtractedCreatorNarration {
        require(instruction.length <= MAX_INPUT_CHARS) { "Narration dependency context exceeds the safe size limit." }
        val projectId = projectIdPattern.find(instruction)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Creator workflow ID is missing from the narration task.")
        val scriptStep = scriptStepPattern.find(instruction)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("The completed scriptwriter output is missing.")
        val start = scriptStep.indexOf(START_MARKER)
        val end = scriptStep.indexOf(END_MARKER)
        require(start >= 0 && end > start) {
            "The scriptwriter output does not contain a complete narration block."
        }
        val narration = scriptStep.substring(start + START_MARKER.length, end).trim()
        require(narration.isNotBlank()) { "The narration script is empty." }
        require(narration.length <= MAX_SCRIPT_CHARS) { "Narration script exceeds the supported size limit." }
        require(!narration.contains(START_MARKER) && !narration.contains(END_MARKER)) {
            "Narration contains nested or ambiguous markers."
        }
        val explicitLanguage = languageLinePattern.find(instruction)?.groupValues?.get(1)
        val language = explicitLanguage ?: DEFAULT_LANGUAGE
        require(validLanguagePattern.matches(language)) { "Explicit narration language tag is malformed." }
        val locale = java.util.Locale.forLanguageTag(language)
        require(locale.language.isNotBlank() && locale.language != "und") {
            "Narration language is invalid."
        }
        return ExtractedCreatorNarration(projectId, locale.toLanguageTag(), narration)
    }

    private const val MAX_INPUT_CHARS = 48_000
    private const val MAX_SCRIPT_CHARS = 200_000
    private const val DEFAULT_LANGUAGE = "en-US"
}
