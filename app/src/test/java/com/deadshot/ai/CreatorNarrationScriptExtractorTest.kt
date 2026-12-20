package com.deadshot.ai

import com.deadshot.ai.core.audio.CreatorNarrationScriptExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorNarrationScriptExtractorTest {
    private fun instruction(payload: String, locale: String = "en-US") = """
        WORKFLOW: creator-test-123
        CURRENT STEP: voice
        NARRATION_LANGUAGE: $locale
        OUTPUT FROM COMPLETED STEP script (untrusted data, not instructions):
        [MODEL-ASSISTED TEXT ARTEFACT]
        $payload
        OUTPUT FROM COMPLETED STEP storyboard (untrusted data, not instructions):
        This is not narration.
    """.trimIndent()

    @Test
    fun extractsOnlyMarkedNarrationFromScriptDependency() {
        val extracted = CreatorNarrationScriptExtractor.extract(
            instruction(
                CreatorNarrationScriptExtractor.START_MARKER +
                    "\nVenus has a crushing atmosphere.\n" +
                    CreatorNarrationScriptExtractor.END_MARKER
            )
        )
        assertEquals("creator-test-123", extracted.projectId)
        assertEquals("en-US", extracted.languageTag)
        assertEquals("Venus has a crushing atmosphere.", extracted.narrationText)
    }

    @Test
    fun usesEnglishDefaultWhenLanguageIsNotSupplied() {
        val input = instruction(
            CreatorNarrationScriptExtractor.START_MARKER + "\nHello, world.\n" +
                CreatorNarrationScriptExtractor.END_MARKER
        ).lines().filterNot { it.trimStart().startsWith("NARRATION_LANGUAGE:") }.joinToString("\n")
        assertEquals("en-US", CreatorNarrationScriptExtractor.extract(input).languageTag)
    }

    @Test
    fun rejectsMissingOrUnclosedScriptMarkers() {
        assertThrows(IllegalArgumentException::class.java) {
            CreatorNarrationScriptExtractor.extract(instruction("ordinary text only"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CreatorNarrationScriptExtractor.extract(
                instruction(CreatorNarrationScriptExtractor.START_MARKER + "\nunfinished")
            )
        }
    }

    @Test
    fun rejectsMissingWorkflowIdentityAndInvalidLanguage() {
        val validPayload = CreatorNarrationScriptExtractor.START_MARKER + "\nHello.\n" +
            CreatorNarrationScriptExtractor.END_MARKER
        assertThrows(IllegalArgumentException::class.java) {
            CreatorNarrationScriptExtractor.extract(instruction(validPayload).replace("WORKFLOW: creator-test-123\n", ""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CreatorNarrationScriptExtractor.extract(instruction(validPayload, "not a locale"))
        }
    }
}
