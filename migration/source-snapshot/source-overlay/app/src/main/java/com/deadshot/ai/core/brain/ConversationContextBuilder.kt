package com.deadshot.ai.core.brain

/**
 * Builds bounded short-term context from visible chat lines.
 *
 * Device observations and other locally sensitive outputs can remain visible
 * in the UI while setting includeInModelContext=false so they are never
 * replayed to a later provider request.
 */
data class ConversationContextEntry(
    val isUser: Boolean,
    val text: String,
    val includeInModelContext: Boolean = true
)

object ConversationContextBuilder {
    fun build(
        entries: List<ConversationContextEntry>,
        maxItems: Int = 8,
        maxCharacters: Int = 1_200
    ): String {
        require(maxItems >= 0) { "Conversation context item limit cannot be negative." }
        require(maxCharacters >= 0) { "Conversation context character limit cannot be negative." }
        if (maxItems == 0 || maxCharacters == 0) return ""

        val selected = entries
            .filter { it.includeInModelContext && it.text.isNotBlank() }
            .takeLast(maxItems)
        val output = StringBuilder()
        for (entry in selected) {
            if (output.isNotEmpty()) output.append('\n')
            val remaining = maxCharacters - output.length
            if (remaining <= 0) break
            val line = if (entry.isUser) "User: ${entry.text}" else "DEADSHOT: ${entry.text}"
            output.append(line.take(remaining))
            if (output.length >= maxCharacters) break
        }
        return output.toString()
    }
}
