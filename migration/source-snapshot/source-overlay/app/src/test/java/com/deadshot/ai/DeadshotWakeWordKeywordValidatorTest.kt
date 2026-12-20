package com.deadshot.ai

import com.deadshot.ai.core.audio.DeadshotWakeWordKeywordValidator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadshotWakeWordKeywordValidatorTest {
    private val tokens = """
        ▁ 0
        ▁DE 1
        AD 2
        SH 3
        OT 4
        ▁FOR 5
        EV 6
    """.trimIndent()

    private val deadshotPieces = listOf("▁DE", "AD", "SH", "OT")

    @Test
    fun acceptsTheManifestBoundDeadshotBpeSequence() {
        assertTrue(
            DeadshotWakeWordKeywordValidator.isExpectedDeadshotBpeKeywordFile(
                keywordText = "▁DE AD SH OT\n",
                tokenText = tokens,
                manifestPhrase = "DEADSHOT",
                manifestPieces = deadshotPieces,
            )
        )
    }

    @Test
    fun rejectsAnotherStructurallyValidPhraseWhenManifestSaysDeadshot() {
        assertFalse(
            DeadshotWakeWordKeywordValidator.isExpectedDeadshotBpeKeywordFile(
                keywordText = "▁FOR EV\n",
                tokenText = tokens,
                manifestPhrase = "DEADSHOT",
                manifestPieces = deadshotPieces,
            )
        )
    }

    @Test
    fun rejectsUnexpectedPhraseOrMissingManifestPieces() {
        assertFalse(
            DeadshotWakeWordKeywordValidator.isExpectedDeadshotBpeKeywordFile(
                keywordText = "▁DE AD SH OT\n",
                tokenText = tokens,
                manifestPhrase = "FOREVER",
                manifestPieces = deadshotPieces,
            )
        )
        assertFalse(
            DeadshotWakeWordKeywordValidator.isExpectedDeadshotBpeKeywordFile(
                keywordText = "▁DE AD SH OT\n",
                tokenText = tokens,
                manifestPhrase = "DEADSHOT",
                manifestPieces = emptyList(),
            )
        )
    }

    @Test
    fun rejectsPlainTextNonBpeSuffixAndUnknownTokens() {
        assertFalse(DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile("DEADSHOT\n", tokens))
        assertFalse(DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile("▁DE AD SH OT @DEADSHOT\n", tokens))
        assertFalse(DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile("▁DE AD UNKNOWN\n", tokens))
    }

    @Test
    fun rejectsMultipleKeywordEntriesAndMissingWordBoundary() {
        assertFalse(
            DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile(
                "▁DE AD SH OT\n▁FOR EV\n",
                tokens
            )
        )
        assertFalse(DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile("DE AD", tokens))
    }
}
