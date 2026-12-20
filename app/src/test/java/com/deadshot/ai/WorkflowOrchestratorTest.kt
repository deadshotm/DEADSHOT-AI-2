package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.DeadshotSkill
import com.deadshot.ai.core.skills.SkillRegistry
import com.deadshot.ai.core.workflow.WorkflowOrchestrator
import com.deadshot.ai.core.workflow.WorkflowPlan
import com.deadshot.ai.core.workflow.WorkflowStatus
import com.deadshot.ai.core.workflow.WorkflowStepSpec
import com.deadshot.ai.core.workflow.WorkflowStepStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowOrchestratorTest {
    @Test
    fun stepsRunInDependencyOrderAndPassResultsAsInput() = runBlocking {
        val seen = mutableListOf<String>()
        val registry = SkillRegistry().apply {
            register(testSkill("first") { task ->
                seen += "first"
                Result.success("research output")
            })
            register(testSkill("second") { task ->
                seen += "second"
                Result.success(if (task.instruction.contains("research output")) "script output" else "missing input")
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan(
                "test-workflow",
                "Test workflow",
                listOf(
                    WorkflowStepSpec("second-step", "second", "Write a script", listOf("first-step")),
                    WorkflowStepSpec("first-step", "first", "Research topic")
                )
            )
        )
        assertEquals(listOf("first", "second"), seen)
        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(WorkflowStepStatus.SUCCEEDED, result.steps.first { it.stepId == "second-step" }.status)
    }

    @Test
    fun missingAdapterBlocksAndDoesNotPretendToComplete() = runBlocking {
        val registry = SkillRegistry()
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("test-workflow", "Missing adapter", listOf(
                WorkflowStepSpec("research", "research_verification", "Research", actionKind = ActionKind.CREATE_LOCAL_DRAFT)
            ))
        )
        assertEquals(WorkflowStatus.BLOCKED, result.status)
        assertEquals(WorkflowStepStatus.BLOCKED, result.steps.single().status)
        assertTrue(result.steps.single().message.contains("unknown specialist"))
    }

    @Test
    fun failedDependencySkipsDownstreamStep() = runBlocking {
        val registry = SkillRegistry().apply {
            register(testSkill("first") { Result.failure(IllegalStateException("failed")) })
            register(testSkill("second") { Result.success("should not run") })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("test-workflow", "Failing workflow", listOf(
                WorkflowStepSpec("one", "first", "Fail"),
                WorkflowStepSpec("two", "second", "Continue", listOf("one"))
            ))
        )
        assertEquals(WorkflowStatus.FAILED, result.status)
        assertEquals(WorkflowStepStatus.SKIPPED, result.steps.first { it.stepId == "two" }.status)
    }

    @Test
    fun sensitiveStepPausesAndDoesNotRunNextStep() = runBlocking {
        var secondRan = false
        val registry = SkillRegistry().apply {
            register(testSkill("publish") { Result.success("published") })
            register(testSkill("after") { secondRan = true; Result.success("after") })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("test-workflow", "Sensitive workflow", listOf(
                WorkflowStepSpec("publish", "publish", "Publish output", actionKind = ActionKind.PUBLISH_CONTENT),
                WorkflowStepSpec("after", "after", "Continue", listOf("publish"))
            ))
        )
        assertEquals(WorkflowStatus.PAUSED_FOR_APPROVAL, result.status)
        assertEquals(WorkflowStepStatus.NEEDS_APPROVAL, result.steps.first().status)
        assertEquals(WorkflowStepStatus.PENDING, result.steps.last().status)
        assertTrue(!secondRan)
    }

    @Test
    fun registeredModelAssistedTextProfileCanRunWithoutClaimingMediaRender() = runBlocking {
        val profile = com.deadshot.ai.core.skills.ProfessionalSkillCatalog
            .find("documentary_scriptwriter")!!
            .copy(readiness = com.deadshot.ai.core.skills.SkillReadiness.MODEL_ASSISTED_TEXT_ONLY)
        val registry = SkillRegistry().apply {
            register(testSkill(profile.id) {
                Result.success("[MODEL-ASSISTED TEXT ARTEFACT] Provisional script")
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, listOf(profile))
        val result = runner.execute(
            WorkflowPlan("test-workflow", "Text-only script", listOf(
                WorkflowStepSpec("script", profile.id, "Create a provisional script")
            )),
            sensitivity = com.deadshot.ai.core.brain.DataSensitivity.PUBLIC
        )
        assertEquals(WorkflowStatus.COMPLETED_WITH_TEXT_ONLY_STEPS, result.status)
        assertTrue(result.summary().contains("NOT FINAL MEDIA PRODUCTION"))
        assertTrue(result.steps.single().message.contains("MODEL-ASSISTED TEXT OUTPUT ONLY"))
        assertTrue(result.steps.single().message.contains("No media was rendered"))
    }

 
    @Test
    fun registeredPartialEngineCanRunItsSupportedSubsetAndReportsLimitations() = runBlocking {
        val profile = com.deadshot.ai.core.skills.ProfessionalSkillCatalog
            .find("sound_designer")!!
            .copy(readiness = com.deadshot.ai.core.skills.SkillReadiness.ENGINE_INTEGRATION_IN_PROGRESS)
        val registry = SkillRegistry().apply {
            register(testSkill(profile.id) {
                Result.success("Narration-only PCM WAV artifact · licensed music and SFX not included")
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, listOf(profile))
        val result = runner.execute(
            WorkflowPlan("partial-engine01", "Partial sound engine", listOf(
                WorkflowStepSpec("sound", profile.id, "Create the supported narration master")
            )),
            sensitivity = com.deadshot.ai.core.brain.DataSensitivity.PUBLIC
        )
        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(WorkflowStepStatus.SUCCEEDED, result.steps.single().status)
        assertTrue(result.steps.single().message.contains("PARTIAL ENGINE OUTPUT"))
        assertTrue(result.steps.single().message.contains("Narration-only PCM WAV artifact"))
    }

    @Test
    fun cyclicPlanIsBlockedBeforeAnySkillRuns() = runBlocking {
        var invoked = false
        val registry = SkillRegistry().apply {
            register(testSkill("first") { invoked = true; Result.success("first") })
            register(testSkill("second") { invoked = true; Result.success("second") })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("test-workflow", "Cyclic workflow", listOf(
                WorkflowStepSpec("one", "first", "First", listOf("two")),
                WorkflowStepSpec("two", "second", "Second", listOf("one"))
            ))
        )
        assertEquals(WorkflowStatus.BLOCKED, result.status)
        assertTrue(!invoked)
    }

    @Test
    fun resumeSkipsSuccessfulStepsAndReusesTheirOutputs() = runBlocking {
        var firstCalls = 0
        var secondCalls = 0
        val registry = SkillRegistry().apply {
            register(testSkill("first") { firstCalls++; Result.success("unexpected repeat") })
            register(testSkill("second") { task ->
                secondCalls++
                Result.success(if (task.instruction.contains("saved first output")) "resumed with saved output" else "missing checkpoint")
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val plan = WorkflowPlan("resume-test01", "Resume test", listOf(
            WorkflowStepSpec("first-step", "first", "First"),
            WorkflowStepSpec("second-step", "second", "Second", listOf("first-step"))
        ))
        val result = runner.execute(
            plan,
            sensitivity = com.deadshot.ai.core.brain.DataSensitivity.PUBLIC,
            resumeResults = listOf(
                com.deadshot.ai.core.workflow.WorkflowStepResult(
                    "first-step", "first", WorkflowStepStatus.SUCCEEDED, "saved first output"
                )
            )
        )
        assertEquals(0, firstCalls)
        assertEquals(1, secondCalls)
        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertTrue(result.steps.first { it.stepId == "first-step" }.message.contains("saved first output"))
    }

    @Test
    fun invalidResumeCheckpointBlocksBeforeAnySkillRuns() = runBlocking {
        var invoked = false
        val registry = SkillRegistry().apply {
            register(testSkill("first") { invoked = true; Result.success("first") })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("resume-test02", "Resume test", listOf(
                WorkflowStepSpec("first-step", "first", "First")
            )),
            resumeResults = listOf(
                com.deadshot.ai.core.workflow.WorkflowStepResult(
                    "unknown-step", "first", WorkflowStepStatus.SUCCEEDED, "tampered"
                )
            )
        )
        assertEquals(WorkflowStatus.BLOCKED, result.status)
        assertTrue(!invoked)
    }

    @Test
    fun suspendingProgressCheckpointIsAwaitedBeforeTheNextStepStarts() = runBlocking {
        var firstStepCheckpointSaved = false
        val registry = SkillRegistry().apply {
            register(testSkill("first") { Result.success("first output") })
            register(testSkill("second") {
                assertTrue("The first step checkpoint must be saved before step two runs.", firstStepCheckpointSaved)
                Result.success("second output")
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())

        val result = runner.execute(
            WorkflowPlan("test-workflow", "Checkpoint order", listOf(
                WorkflowStepSpec("first-step", "first", "First step"),
                WorkflowStepSpec("second-step", "second", "Second step", listOf("first-step"))
            )),
            onStep = { step ->
                if (step.stepId == "first-step" && step.status == WorkflowStepStatus.SUCCEEDED) {
                    delay(5)
                    firstStepCheckpointSaved = true
                }
            }
        )

        assertTrue(firstStepCheckpointSaved)
        assertEquals(WorkflowStatus.COMPLETED, result.status)
    }

    @Test
    fun ownerApprovalResumesOnlyTheNamedSensitiveStepAndContinues() = runBlocking {
        var firstCalls = 0
        var publishCalls = 0
        var afterCalls = 0
        val registry = SkillRegistry().apply {
            register(testSkill("first") { firstCalls++; Result.success("saved research") })
            register(testSkill("publish") { publishCalls++; Result.success("owner-approved publish completed") })
            register(testSkill("after") { afterCalls++; Result.success("post-publish step") })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val plan = WorkflowPlan("approval-resume01", "Approval resume", listOf(
            WorkflowStepSpec("research", "first", "Prepare research"),
            WorkflowStepSpec("publish-step", "publish", "Publish", listOf("research"), ActionKind.PUBLISH_CONTENT),
            WorkflowStepSpec("after-step", "after", "Continue", listOf("publish-step"))
        ))

        val paused = runner.execute(plan)
        assertEquals(WorkflowStatus.PAUSED_FOR_APPROVAL, paused.status)
        assertEquals(1, firstCalls)
        assertEquals(0, publishCalls)
        assertEquals(0, afterCalls)

        val resumed = runner.execute(
            plan,
            ownerApprovedStepIds = setOf("publish-step"),
            resumeResults = listOf(
                com.deadshot.ai.core.workflow.WorkflowStepResult(
                    "research", "first", WorkflowStepStatus.SUCCEEDED, "saved research"
                )
            )
        )
        assertEquals(WorkflowStatus.COMPLETED, resumed.status)
        assertEquals(1, firstCalls)
        assertEquals(1, publishCalls)
        assertEquals(1, afterCalls)
        assertEquals(WorkflowStepStatus.SUCCEEDED, resumed.steps.first { it.stepId == "publish-step" }.status)
    }

    private fun testSkill(
        id: String,
        action: suspend (BrainTask) -> Result<String>
    ): DeadshotSkill = object : DeadshotSkill {
        override val id: String = id
        override val displayName: String = id
        override suspend fun execute(task: BrainTask): Result<String> = action(task)
    }
}
