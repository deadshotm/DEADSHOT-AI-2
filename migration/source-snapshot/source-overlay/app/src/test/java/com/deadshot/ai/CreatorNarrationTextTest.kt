package com.deadshot.ai

import com.deadshot.ai.core.audio.CreatorNarrationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorNarrationTextTest {
    @Test
    fun removesCommonMarkdownFormattingWithoutDroppingSpokenText() {
        val actual = CreatorNarrationText.normalize(
            "# Chapter One\n\n- Venus is hot.\n**Its atmosphere is dense.**"
        )
        assertTrue(actual.contains("Chapter One"))
        assertTrue(actual.contains("Venus is hot."))
        assertTrue(actual.contains("Its atmosphere is dense."))
        assertFalse(actual.contains("**"))
    }

    @Test
    fun chunksLongScriptWithinRequestedLimitAndPreservesContent() {
        val sentence = "Venus has a very dense atmosphere. "
        val input = sentence.repeat(250)
        val chunks = CreatorNarrationText.chunk(input, 300)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 300 })
        assertEquals(input.trim(), chunks.joinToString(" "))
    }

    @Test
    fun emptyTextProducesNoChunksAndInvalidChunkSizeIsRejected() {
        assertTrue(CreatorNarrationText.chunk("  ", 300).isEmpty())
        try {
            CreatorNarrationText.chunk("Valid text.", 20)
            throw AssertionError("Small chunk sizes must be rejected.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("too small"))
        }
    }
}
