package com.deadshot.ai

import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.workflow.WorkflowCheckpointCodec
import com.deadshot.ai.core.workflow.WorkflowPlan
import com.deadshot.ai.core.workflow.WorkflowStepResult
import com.deadshot.ai.core.workflow.WorkflowStepSpec
import com.deadshot.ai.core.workflow.WorkflowStepStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowCheckpointCodecTest {
    private val plan = WorkflowPlan(
        "creator-resume01",
        "Resume-safe documentary",
        listOf(
            WorkflowStepSpec("research", "research", "Prepare source ledger"),
            WorkflowStepSpec("script", "script", "Write script", listOf("research"), ActionKind.CREATE_LOCAL_DRAFT)
        )
    )

    @Test
    fun roundTripsValidatedPlanAndSuccessfulDependencyOutput() {
        val completed = WorkflowStepResult(
            "research",
            "research",
            WorkflowStepStatus.SUCCEEDED,
            "Verified source ledger output"
        )
        val encoded = WorkflowCheckpointCodec.encode(plan, listOf(completed))
        val decoded = WorkflowCheckpointCodec.decode(encoded, setOf("research", "script"))
        assertEquals(plan, decoded.plan)
        assertEquals(listOf(completed), decoded.completedSteps)
    }

    @Test
    fun boundsAllTwentyCompletedStepOutputsWithinCheckpointLimit() {
        val maximumPlan = WorkflowPlan(
            "creator-max-checkpoint",
            "Maximum-size checkpoint",
            (0 until 20).map { index ->
                WorkflowStepSpec("step-$index", "research", "Complete step $index")
            }
        )
        val maximumResults = maximumPlan.steps.map { step ->
            WorkflowStepResult(
                step.id,
                step.skillId,
                WorkflowStepStatus.SUCCEEDED,
                "x".repeat(4_000)
            )
        }

        val encoded = WorkflowCheckpointCodec.encode(maximumPlan, maximumResults)
        assertTrue(encoded.length <= 48_000)
        val decoded = WorkflowCheckpointCodec.decode(encoded, setOf("research"))
        assertEquals(20, decoded.completedSteps.size)
        assertTrue(decoded.completedSteps.all { it.message.length <= 1_000 })
    }

    @Test
    fun rejectsFailedStepMarkedAsCompleted() {
        val failed = WorkflowStepResult("research", "research", WorkflowStepStatus.FAILED, "not done")
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowCheckpointCodec.encode(plan, listOf(failed))
        }
    }

    @Test
    fun rejectsUnknownSpecialistInStoredPlan() {
        val encoded = WorkflowCheckpointCodec.encode(
            plan.copy(steps = listOf(WorkflowStepSpec("research", "research", "Prepare source ledger"))),
            emptyList()
        )
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowCheckpointCodec.decode(encoded, emptySet())
        }
    }

    @Test
    fun rejectsACompletedStepWhenItsDependencyIsNotCompleted() {
        val encoded = WorkflowCheckpointCodec.encode(
            plan,
            emptyList()
        )
        val tampered = encoded.replace(
            "\"completed_steps\":[]",
            "\"completed_steps\":[{\"id\":\"script\",\"skill_id\":\"script\",\"message\":\"script output\"}]"
        )
        assertThrows(IllegalArgumentException::class.java) {
            WorkflowCheckpointCodec.decode(tampered, setOf("research", "script"))
        }
    }
}
