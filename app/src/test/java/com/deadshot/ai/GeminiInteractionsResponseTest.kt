package com.deadshot.ai

import com.deadshot.ai.core.providers.extractGeminiOutputText
import com.deadshot.ai.core.providers.GEMINI_INTERACTIONS_ENDPOINT
import com.deadshot.ai.core.providers.GeminiConfigurationStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiInteractionsResponseTest {

    @Test
    fun extractsModelOutputFromOfficialStepsTimelineShape() {
        val response = JSONObject(
            """
            {
              "id": "interaction_test",
              "status": "completed",
              "steps": [
                { "type": "thought", "signature": "not-user-visible" },
                {
                  "type": "model_output",
                  "content": [
                    { "type": "text", "text": "Hello from Gemini." }
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        assertEquals("Hello from Gemini.", extractGeminiOutputText(response))
    }

    @Test
    fun usesCurrentInteractionsEndpointAndFreeTierFriendlyDefaultModel() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/interactions",
            GEMINI_INTERACTIONS_ENDPOINT
        )
        assertEquals("gemini-3.5-flash-lite", GeminiConfigurationStore.DEFAULT_MODEL)
    }

    @Test
    fun prefersOutputTextConvenienceFieldWhenPresent() {
        val response = JSONObject(
            """
            {
              "output_text": "Preferred answer",
              "steps": [
                { "type": "model_output", "content": [{ "type": "text", "text": "Other answer" }] }
              ]
            }
            """.trimIndent()
        )

        assertEquals("Preferred answer", extractGeminiOutputText(response))
    }
}
