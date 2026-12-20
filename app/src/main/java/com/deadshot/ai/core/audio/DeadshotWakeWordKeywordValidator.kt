package com.deadshot.ai.core.audio

/**
 * Structural and provenance guard for the English sherpa-onnx BPE keyword file.
 *
 * For BPE modeling units Sherpa expects only space-separated BPE pieces.
 * The original phrase is bound to the generated pieces by the CI provenance
 * manifest; BPE keyword files do not use the @ORIGINAL suffix.
 */
object DeadshotWakeWordKeywordValidator {
    fun isExpectedDeadshotBpeKeywordFile(
        keywordText: String,
        tokenText: String,
        manifestPhrase: String,
        manifestPieces: List<String>,
    ): Boolean {
        if (manifestPhrase != "DEADSHOT" || manifestPieces.isEmpty()) return false
        val expectedText = manifestPieces.joinToString(" ", postfix = "\n")
        return keywordText == expectedText && isValidBpeKeywordFile(keywordText, tokenText)
    }

    fun isValidBpeKeywordFile(keywordText: String, tokenText: String): Boolean {
        val vocabulary = tokenText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.split(Regex("\\s+"), limit = 2).first() }
            .toSet()
        if (vocabulary.isEmpty()) return false

        val keywordLines = keywordText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        if (keywordLines.size != 1) return false

        val pieces = keywordLines.single().split(Regex("\\s+"))
        if (pieces.isEmpty() || !pieces.first().startsWith("▁")) return false
        if (pieces.any { it.startsWith("@") || it.startsWith(":") || it.startsWith("#") }) return false
        return pieces.all { it in vocabulary }
    }
}
