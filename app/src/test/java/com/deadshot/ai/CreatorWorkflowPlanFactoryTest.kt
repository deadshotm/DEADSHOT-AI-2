package com.deadshot.ai

import com.deadshot.ai.core.workflow.CreatorWorkflowPlanFactory
import com.deadshot.ai.core.workflow.WorkflowPlan
import com.deadshot.ai.core.workflow.WorkflowStepSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorWorkflowPlanFactoryTest {
    @Test
    fun documentaryFallbackBuildsSequentialMultiSkillPipeline() {
        val plan = CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", "Venus")
        assertEquals(14, plan.steps.size)
        assertEquals("Venus", plan.steps.first().instruction.substringAfter("OWNER-SELECTED TOPIC: "))
        assertEquals("research_verification", plan.steps.first().skillId)
        assertEquals("documentary_quality_controller", plan.steps.first { it.id == "qa" }.skillId)
        assertTrue(plan.steps.first { it.id == "qa" }.dependsOn.containsAll(
            listOf("research", "script", "storyboard", "sound", "edit", "rights", "packaging")
        ))
        assertTrue(plan.steps.first { it.id == "timeline" }.dependsOn.containsAll(
            listOf("research", "script", "storyboard", "motion", "voice")
        ))
    }

    @Test
    fun shortsAndResearchFormatsUseSmallerPipelines() {
        val shorts = CreatorWorkflowPlanFactory.create("creator-short01", "YouTube Shorts", "Mars")
        val research = CreatorWorkflowPlanFactory.create("creator-research01", "Research & Script", "Oceans")
        assertTrue(shorts.steps.size < 13)
        assertEquals(5, research.steps.size)
        assertTrue(shorts.steps.all { it.actionKind.name == "CREATE_LOCAL_DRAFT" })
        assertTrue(shorts.steps.first { it.id == "timeline" }.dependsOn.containsAll(
            listOf("research", "script", "visuals", "motion", "voice")
        ))
    }


    @Test
    fun creatorResearchStepUsesAuthoritativeOwnerSelectedTopic() {
        val plan = WorkflowPlan(
            id = "creator-test01",
            title = "Documentary",
            steps = listOf(
                WorkflowStepSpec(
                    id = "research",
                    skillId = "research_verification",
                    instruction = "Build a research ledger.\nOWNER-SELECTED TOPIC: model-invented topic"
                )
            )
        )

        val updated = CreatorWorkflowPlanFactory.attachOwnerSelectedTopic(plan, "Venus atmosphere")
        val instruction = updated.steps.single().instruction
        assertTrue(instruction.contains("OWNER-SELECTED TOPIC: Venus atmosphere"))
        assertFalse(instruction.contains("model-invented topic"))
        assertTrue(instruction.length <= 3_000)
    }

    @Test
    fun documentaryPlanMissingCoreSpecialistIsDetected() {
        val complete = CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", "Venus")
        val incomplete = complete.copy(
            steps = complete.steps.filterNot { it.skillId == "sound_designer" }
        )

        assertEquals(
            listOf("sound_designer"),
            CreatorWorkflowPlanFactory.missingRequiredSkillIds("YouTube Documentary", incomplete)
        )
    }

    @Test
    fun completeBuiltInPipelinesContainEveryRequiredSpecialist() {
        val documentary = CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", "Venus")
        val shorts = CreatorWorkflowPlanFactory.create("creator-short01", "YouTube Shorts", "Mars")
        val research = CreatorWorkflowPlanFactory.create("creator-research01", "Research & Script", "Oceans")

        assertTrue(CreatorWorkflowPlanFactory.missingRequiredSkillIds("YouTube Documentary", documentary).isEmpty())
        assertTrue(CreatorWorkflowPlanFactory.missingRequiredSkillIds("YouTube Shorts", shorts).isEmpty())
        assertTrue(CreatorWorkflowPlanFactory.missingRequiredSkillIds("Research & Script", research).isEmpty())
    }

    @Test
    fun selectedChannelMemoryIsInjectedIntoEverySpecialistStep() {
        val base = CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", "Venus")
        val updated = CreatorWorkflowPlanFactory.attachChannelProfile(
            base, "the_cosmic_lens", "The Cosmic Lens",
            "Global English science documentary channel. One fixed primary narrator."
        )
        assertTrue(updated.steps.all { it.instruction.contains("CHANNEL_ID: the_cosmic_lens") })
        assertTrue(updated.steps.all { it.instruction.contains("CHANNEL_NAME: The Cosmic Lens") })
        assertTrue(updated.steps.all { it.instruction.contains("CHANNEL_PROFILE_MEMORY:") })
        assertTrue(updated.steps.first { it.skillId == "voice_director" }.instruction.contains("One fixed primary narrator"))
    }

    @Test
    fun updatingChannelMemoryReplacesOldContextWithoutLeakingBetweenChannels() {
        val base = CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", "Venus")
        val first = CreatorWorkflowPlanFactory.attachChannelProfile(base, "the_cosmic_lens", "The Cosmic Lens", "Old memory")
        val updated = CreatorWorkflowPlanFactory.attachChannelProfile(first, "personal_channel", "My Personal Channel", "New memory")
        val instruction = updated.steps.first().instruction
        assertTrue(instruction.contains("CHANNEL_ID: personal_channel"))
        assertTrue(instruction.contains("CHANNEL_PROFILE_MEMORY: New memory"))
        assertFalse(instruction.contains("CHANNEL_ID: the_cosmic_lens"))
        assertFalse(instruction.contains("Old memory"))
    }

    @Test
    fun invalidTopicIsRejected() {
        try {
            CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", " ")
            throw AssertionError("Blank topic must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
