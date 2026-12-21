package com.deadshot.ai

import com.deadshot.ai.core.brain.formatProviderFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class DeadshotBrainDiagnosticsTest {
    @Test
    fun providerFailureListsActualProviderIds() {
        assertEquals(
            "All eligible AI providers failed: local_qwen, gemini.",
            formatProviderFailure(listOf("local_qwen", "gemini"))
        )
    }

    @Test
    fun providerFailureHandlesEmptyCandidateList() {
        assertEquals(
            "All eligible AI providers failed: .",
            formatProviderFailure(emptyList())
        )
    }
}
