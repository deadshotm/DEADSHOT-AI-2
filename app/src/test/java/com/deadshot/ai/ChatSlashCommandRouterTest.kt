package com.deadshot.ai

import com.deadshot.ai.core.skills.ChatSlashCommandRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSlashCommandRouterTest {
    @Test
    fun studioCommandCreatesTheExistingCreatorWorkflowRequest() {
        val command = ChatSlashCommandRouter.parse("/studio Venus — Earth's Evil Twin")
        requireNotNull(command)
        assertTrue(command.startsCreatorWorkflow)
        assertTrue(command.modelPrompt.startsWith("START AUTONOMOUS CONTENT WORKFLOW"))
        assertTrue(command.modelPrompt.contains("documentary_scriptwriter"))
        assertTrue(command.modelPrompt.contains("The Cosmic Lens"))
        assertTrue(command.modelPrompt.contains("Venus"))
    }

    @Test
    fun analysisAndIntelCommandsRouteToBackendSkills() {
        val analysis = requireNotNull(ChatSlashCommandRouter.parse("/analyze my channel retention"))
        val intel = requireNotNull(ChatSlashCommandRouter.parse("/intel space documentary trends"))
        assertFalse(analysis.startsCreatorWorkflow)
        assertTrue(analysis.modelPrompt.contains("YouTube Channel & Analytics Strategist"))
        assertTrue(intel.modelPrompt.contains("youtube_channel_analyst"))
    }

    @Test
    fun scriptCommandIsAvailableAndUnknownCommandsAreIgnored() {
        val script = requireNotNull(ChatSlashCommandRouter.parse("/script Venus atmosphere"))
        assertTrue(script.modelPrompt.contains("documentary_scriptwriter"))
        assertEquals(null, ChatSlashCommandRouter.parse("/unknown something"))
        assertEquals(null, ChatSlashCommandRouter.parse("/studio"))
    }
}
