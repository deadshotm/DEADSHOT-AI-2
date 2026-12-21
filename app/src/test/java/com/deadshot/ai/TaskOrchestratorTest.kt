package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.brain.TaskExecutionJournal
import com.deadshot.ai.core.brain.TaskStatus
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.DeadshotSkill
import com.deadshot.ai.core.skills.SkillRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TaskOrchestratorTest {
    @Test
    fun sensitiveActionWaitsForExplicitOwnerApproval() = runBlocking {
        var executed = false
        val registry = registry { executed = true; Result.success("done") }
        val result = TaskOrchestrator(registry).execute(
            BrainTask("task-1", "Send a message", "test", ActionKind.SEND_MESSAGE)
        )
        assertEquals(TaskStatus.NEEDS_APPROVAL, result.status)
        assertFalse(executed)
    }

    @Test
    fun ownerApprovalAllowsRegisteredSensitiveSkill() = runBlocking {
        val registry = registry { Result.success("sent") }
        val result = TaskOrchestrator(registry).execute(
            BrainTask("task-2", "Send a message", "test", ActionKind.SEND_MESSAGE),
            ownerApproved = true
        )
        assertEquals(TaskStatus.SUCCEEDED, result.status)
        assertEquals("sent", result.message)
    }

    @Test
    fun unknownSkillIsBlocked() = runBlocking {
        val result = TaskOrchestrator(SkillRegistry()).execute(
            BrainTask("task-3", "Do a task", "missing", ActionKind.CREATE_LOCAL_DRAFT)
        )
        assertEquals(TaskStatus.BLOCKED, result.status)
    }

    @Test
    fun cancellationIsNotConvertedToTaskFailure() = runBlocking {
        val registry = registry { throw CancellationException("cancel requested") }
        try {
            TaskOrchestrator(registry).execute(
                BrainTask("task-4", "Read a local file", "test", ActionKind.READ_LOCAL_FILE)
            )
            throw AssertionError("Cancellation must propagate.")
        } catch (cancelled: CancellationException) {
            assertEquals("cancel requested", cancelled.message)
        }
    }


    @Test
    fun journalsRunningAndCompletedTaskStates() = runBlocking {
        val recorded = mutableListOf<TaskStatus>()
        val journal = object : TaskExecutionJournal {
            override fun record(task: BrainTask, status: TaskStatus, message: String, nowEpochMs: Long) {
                recorded += status
            }
            override fun list() = emptyList<com.deadshot.ai.core.brain.TaskJournalEntry>()
        }
        val registry = registry { Result.success("done") }
        val result = TaskOrchestrator(registry, journal).execute(
            BrainTask("journal-task", "Read a local file", "test", ActionKind.READ_LOCAL_FILE)
        )
        assertEquals(TaskStatus.SUCCEEDED, result.status)
        assertEquals(listOf(TaskStatus.RUNNING, TaskStatus.SUCCEEDED), recorded)
    }

    @Test
    fun journalFailureBlocksExecutionBeforeSkillRuns() = runBlocking {
        var executed = false
        val journal = object : TaskExecutionJournal {
            override fun record(task: BrainTask, status: TaskStatus, message: String, nowEpochMs: Long) {
                throw IllegalStateException("storage unavailable")
            }
            override fun list() = emptyList<com.deadshot.ai.core.brain.TaskJournalEntry>()
        }
        val result = TaskOrchestrator(registry { executed = true; Result.success("done") }, journal).execute(
            BrainTask("journal-block", "Read a local file", "test", ActionKind.READ_LOCAL_FILE)
        )
        assertEquals(TaskStatus.BLOCKED, result.status)
        assertFalse(executed)
    }

    private fun registry(action: suspend () -> Result<String>): SkillRegistry = SkillRegistry().apply {
        register(object : DeadshotSkill {
            override val id = "test"
            override val displayName = "Test skill"
            override suspend fun execute(task: BrainTask): Result<String> = action()
        })
    }
}
