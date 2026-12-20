package com.deadshot.ai

import com.deadshot.ai.core.providers.extractQwenChatCompletionText
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class QwenCloudProviderTest {
    @Test
    fun extractsPlainAssistantContentFromChatCompletion() {
        val response = JSONObject(
            """{"choices":[{"message":{"role":"assistant","content":"Qwen Cloud answer."}}]}"""
        )
        assertEquals("Qwen Cloud answer.", extractQwenChatCompletionText(response))
    }

    @Test
    fun joinsTextPartsWhenAssistantContentIsAnArray() {
        val response = JSONObject(
            """{"choices":[{"message":{"role":"assistant","content":[{"type":"text","text":"First part."},{"type":"text","text":"Second part."}]}}]}"""
        )
        assertEquals("First part.\nSecond part.", extractQwenChatCompletionText(response))
    }
}
