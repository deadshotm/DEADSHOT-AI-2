package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.DeadshotSkill
import com.deadshot.ai.core.skills.SkillConcurrencyMode
import com.deadshot.ai.core.skills.SkillRegistry
import com.deadshot.ai.core.skills.ProfessionalSkillRegistrar
import com.deadshot.ai.core.skills.SkillReadiness
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.workflow.WorkflowOrchestrator
import com.deadshot.ai.core.workflow.WorkflowPlan
import com.deadshot.ai.core.workflow.WorkflowStatus
import com.deadshot.ai.core.workflow.WorkflowStepSpec
import com.deadshot.ai.core.workflow.WorkflowStepStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DynamicMultiAgentOrchestratorTest {
    @Test
    fun independentParallelSafeAgentsActuallyOverlap() = runBlocking {
        val started = AtomicInteger(0)
        val bothStarted = CompletableDeferred<Unit>()
        val registry = SkillRegistry().apply {
            register(skill("research-a", SkillConcurrencyMode.PARALLEL_SAFE) {
                overlapBarrier(started, bothStarted)
            })
            register(skill("research-b", SkillConcurrencyMode.PARALLEL_SAFE) {
                overlapBarrier(started, bothStarted)
            })
        }
        val runner = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
        val result = runner.execute(
            WorkflowPlan("parallel-test01", "Parallel test", listOf(
                WorkflowStepSpec("a", "research-a", "Independent read task A"),
                WorkflowStepSpec("b", "research-b", "Independent read task B")
            ))
        )

        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(2, started.get())
        assertTrue(result.steps.all { it.status == WorkflowStepStatus.SUCCEEDED })
    }


    @Test
    fun realStatelessSpecialistAdaptersRunAsSeparateConcurrentAgents() = runBlocking {
        val started = AtomicInteger(0)
        val bothStarted = CompletableDeferred<Unit>()
        val registry = SkillRegistry()
        val targetSkillIds = setOf("documentary_story_architect", "documentary_scriptwriter")
        // Match DeadshotRuntime: execution readiness comes from runtimeProfiles(),
        // never from the specified-only catalogue definitions returned by find().
        val profiles = ProfessionalSkillCatalog.runtimeProfiles()
            .filter { it.id in targetSkillIds }
        assertEquals(targetSkillIds, profiles.map { it.id }.toSet())
        assertTrue(profiles.all { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY })

        // Exercise the same registrar path used by the Android composition root.
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = registry,
            profiles = profiles,
            generate = { _: ModelRequest ->
                if (started.incrementAndGet() == 2) bothStarted.complete(Unit)
                val overlapped = withTimeoutOrNull(750) { bothStarted.await(); true } ?: false
                if (!overlapped) {
                    Result.failure(IllegalStateException("Text specialist agents did not overlap."))
                } else {
                    Result.success(ModelResponse("Provisional text output.", "test-provider"))
                }
            }
        )

        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, profiles)
            .execute(
                WorkflowPlan("real-agent-test", "Real specialist overlap", listOf(
                    WorkflowStepSpec("story", "documentary_story_architect", "Build a story outline"),
                    WorkflowStepSpec("script", "documentary_scriptwriter", "Draft provisional narration")
                )),
                sensitivity = DataSensitivity.PUBLIC
            )

        assertEquals(WorkflowStatus.COMPLETED_WITH_TEXT_ONLY_STEPS, result.status)
        assertEquals(2, started.get())
        assertTrue(result.steps.all { it.status == WorkflowStepStatus.SUCCEEDED })
    }

    @Test
    fun parallelBatchNeverExceedsTwoAgents() = runBlocking {
        val active = AtomicInteger(0)
        val maximum = AtomicInteger(0)
        val registry = SkillRegistry()
        listOf("agent-a", "agent-b", "agent-c").forEach { id ->
            registry.register(skill(id, SkillConcurrencyMode.PARALLEL_SAFE) {
                val now = active.incrementAndGet()
                maximum.updateAndGet { old -> maxOf(old, now) }
                try {
                    delay(40)
                    Result.success("finished")
                } finally {
                    active.decrementAndGet()
                }
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("parallel-cap01", "Parallel cap", listOf(
                    WorkflowStepSpec("a", "agent-a", "A"),
                    WorkflowStepSpec("b", "agent-b", "B"),
                    WorkflowStepSpec("c", "agent-c", "C")
                ))
            )

        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(2, maximum.get())
        assertEquals(0, active.get())
    }

    @Test
    fun serialOnlyAgentsDoNotOverlapEvenWhenIndependent() = runBlocking {
        val active = AtomicInteger(0)
        val maximum = AtomicInteger(0)
        val registry = SkillRegistry()
        listOf("serial-a", "serial-b").forEach { id ->
            registry.register(skill(id, SkillConcurrencyMode.SERIAL_ONLY) {
                val now = active.incrementAndGet()
                maximum.updateAndGet { old -> maxOf(old, now) }
                try {
                    delay(30)
                    Result.success("finished")
                } finally {
                    active.decrementAndGet()
                }
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("serial-test01", "Serial test", listOf(
                    WorkflowStepSpec("a", "serial-a", "A"),
                    WorkflowStepSpec("b", "serial-b", "B")
                ))
            )

        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(1, maximum.get())
    }

    @Test
    fun sensitiveActionIsAnApprovalBarrierAndNeverSharesAParallelBatch() = runBlocking {
        var publishRan = false
        var safeRan = false
        val registry = SkillRegistry().apply {
            register(skill("safe-reader", SkillConcurrencyMode.PARALLEL_SAFE) {
                safeRan = true
                Result.success("read completed")
            })
            register(skill("publisher", SkillConcurrencyMode.PARALLEL_SAFE) {
                publishRan = true
                Result.success("published")
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("approval-barrier01", "Approval barrier", listOf(
                    WorkflowStepSpec("publish", "publisher", "Publish", actionKind = ActionKind.PUBLISH_CONTENT),
                    WorkflowStepSpec("read", "safe-reader", "Read-only independent task")
                ))
            )

        assertEquals(WorkflowStatus.PAUSED_FOR_APPROVAL, result.status)
        assertTrue(safeRan)
        assertTrue(!publishRan)
        assertEquals(
            WorkflowStepStatus.NEEDS_APPROVAL,
            result.steps.first { it.stepId == "publish" }.status
        )
    }


    @Test
    fun failureSkipsOnlyDependentAgentAndKeepsIndependentBranchResult() = runBlocking {
        val registry = SkillRegistry().apply {
            register(skill("failing", SkillConcurrencyMode.PARALLEL_SAFE) {
                Result.failure(IllegalStateException("source branch failed"))
            })
            register(skill("independent", SkillConcurrencyMode.PARALLEL_SAFE) {
                delay(15)
                Result.success("independent evidence collected")
            })
            register(skill("dependent", SkillConcurrencyMode.SERIAL_ONLY) {
                Result.success("must never run after failed dependency")
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("failure-isolation01", "Failure isolation", listOf(
                    WorkflowStepSpec("failed", "failing", "Fail"),
                    WorkflowStepSpec("independent", "independent", "Independent"),
                    WorkflowStepSpec("downstream", "dependent", "Depends on failure", listOf("failed"))
                ))
            )

        assertEquals(WorkflowStatus.FAILED, result.status)
        assertEquals(WorkflowStepStatus.FAILED, result.steps.single { it.stepId == "failed" }.status)
        assertEquals(WorkflowStepStatus.SUCCEEDED, result.steps.single { it.stepId == "independent" }.status)
        assertEquals(WorkflowStepStatus.SKIPPED, result.steps.single { it.stepId == "downstream" }.status)
    }

    @Test
    fun descendantsWaitForAllDeclaredDependencies() = runBlocking {
        val finished = mutableSetOf<String>()
        val registry = SkillRegistry().apply {
            register(skill("left", SkillConcurrencyMode.PARALLEL_SAFE) {
                delay(20)
                synchronized(finished) { finished += "left" }
                Result.success("left output")
            })
            register(skill("right", SkillConcurrencyMode.PARALLEL_SAFE) {
                delay(35)
                synchronized(finished) { finished += "right" }
                Result.success("right output")
            })
            register(skill("join", SkillConcurrencyMode.SERIAL_ONLY) {
                val snapshot = synchronized(finished) { finished.toSet() }
                Result.success(if (snapshot == setOf("left", "right")) "joined" else "premature")
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("dag-join-test", "DAG join", listOf(
                    WorkflowStepSpec("join", "join", "Join", listOf("left", "right")),
                    WorkflowStepSpec("left", "left", "Left"),
                    WorkflowStepSpec("right", "right", "Right")
                ))
            )

        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertTrue(result.steps.single { it.stepId == "join" }.message.contains("joined"))
    }


    @Test
    fun suspendingProgressCallbacksAreSerializedAcrossParallelAgents() = runBlocking {
        val activeCallbacks = AtomicInteger(0)
        val maximumCallbacks = AtomicInteger(0)
        val registry = SkillRegistry().apply {
            register(skill("progress-a", SkillConcurrencyMode.PARALLEL_SAFE) {
                delay(10)
                Result.success("A")
            })
            register(skill("progress-b", SkillConcurrencyMode.PARALLEL_SAFE) {
                delay(10)
                Result.success("B")
            })
        }
        val result = WorkflowOrchestrator(TaskOrchestrator(registry), registry, emptyList())
            .execute(
                WorkflowPlan("progress-lock01", "Progress lock", listOf(
                    WorkflowStepSpec("a", "progress-a", "A"),
                    WorkflowStepSpec("b", "progress-b", "B")
                )),
                onStep = {
                    val now = activeCallbacks.incrementAndGet()
                    maximumCallbacks.updateAndGet { old -> maxOf(old, now) }
                    try {
                        delay(15)
                    } finally {
                        activeCallbacks.decrementAndGet()
                    }
                }
            )

        assertEquals(WorkflowStatus.COMPLETED, result.status)
        assertEquals(1, maximumCallbacks.get())
        assertEquals(0, activeCallbacks.get())
    }

    private suspend fun overlapBarrier(
        started: AtomicInteger,
        bothStarted: CompletableDeferred<Unit>
    ): Result<String> {
        if (started.incrementAndGet() == 2) bothStarted.complete(Unit)
        val overlapped = withTimeoutOrNull(750) { bothStarted.await(); true } ?: false
        return if (overlapped) Result.success("both agents overlapped")
        else Result.failure(IllegalStateException("parallel-safe agents were not scheduled concurrently"))
    }

    private fun skill(
        id: String,
        mode: SkillConcurrencyMode,
        action: suspend () -> Result<String>
    ): DeadshotSkill = object : DeadshotSkill {
        override val id: String = id
        override val displayName: String = id
        override val concurrencyMode: SkillConcurrencyMode = mode
        override suspend fun execute(task: BrainTask): Result<String> = action()
    }
}
