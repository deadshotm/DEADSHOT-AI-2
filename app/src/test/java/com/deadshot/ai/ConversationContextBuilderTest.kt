package com.deadshot.ai

import com.deadshot.ai.core.brain.ConversationContextBuilder
import com.deadshot.ai.core.brain.ConversationContextEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConversationContextBuilderTest {
    @Test
    fun excludedDeviceObservationNeverEntersFutureProviderContext() {
        val built = ConversationContextBuilder.build(
            listOf(
                ConversationContextEntry(true, "Please inspect my screen"),
                ConversationContextEntry(false, "Bank balance: private value", includeInModelContext = false),
                ConversationContextEntry(true, "Now explain the app I opened")
            )
        )
        assertTrueText(built, "Please inspect my screen")
        assertTrueText(built, "Now explain the app I opened")
        assertFalse(built.contains("Bank balance"))
    }

    @Test
    fun takesLastEligibleItemsAndKeepsSpeakerLabels() {
        val built = ConversationContextBuilder.build(
            listOf(
                ConversationContextEntry(true, "old one"),
                ConversationContextEntry(false, "private excluded", includeInModelContext = false),
                ConversationContextEntry(false, "recent answer"),
                ConversationContextEntry(true, "latest question")
            ),
            maxItems = 2
        )
        assertEquals("DEADSHOT: recent answer\nUser: latest question", built)
    }

    @Test
    fun enforcesCharacterLimit() {
        val built = ConversationContextBuilder.build(
            listOf(ConversationContextEntry(true, "abcdefghijklmnopqrstuvwxyz")),
            maxCharacters = 15
        )
        org.junit.Assert.assertTrue(built.length <= 15)
    }

    private fun assertTrueText(value: String, expected: String) {
        org.junit.Assert.assertTrue(value.contains(expected))
    }
}
