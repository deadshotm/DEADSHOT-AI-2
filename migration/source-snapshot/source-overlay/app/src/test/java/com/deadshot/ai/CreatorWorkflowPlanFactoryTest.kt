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
        assertEquals(13, plan.steps.size)
        assertEquals("Venus", plan.steps.first().instruction.substringAfter("OWNER-SELECTED TOPIC: "))
        assertEquals("research_verification", plan.steps.first().skillId)
        assertEquals("documentary_quality_controller", plan.steps.first { it.id == "qa" }.skillId)
        assertTrue(plan.steps.first { it.id == "qa" }.dependsOn.containsAll(
            listOf("research", "script", "storyboard", "sound", "edit", "rights", "packaging")
        ))
    }

    @Test
    fun shortsAndResearchFormatsUseSmallerPipelines() {
        val shorts = CreatorWorkflowPlanFactory.create("creator-short01", "YouTube Shorts", "Mars")
        val research = CreatorWorkflowPlanFactory.create("creator-research01", "Research & Script", "Oceans")
        assertTrue(shorts.steps.size < 13)
        assertEquals(5, research.steps.size)
        assertTrue(shorts.steps.all { it.actionKind.name == "CREATE_LOCAL_DRAFT" })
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
    fun invalidTopicIsRejected() {
        try {
            CreatorWorkflowPlanFactory.create("creator-test01", "YouTube Documentary", " ")
            throw AssertionError("Blank topic must be rejected.")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
