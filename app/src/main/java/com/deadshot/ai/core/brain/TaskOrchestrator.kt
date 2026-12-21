package com.deadshot.ai.core.brain

import com.deadshot.ai.core.domain.ActionRiskPolicy
import com.deadshot.ai.core.skills.SkillRegistry
import kotlinx.coroutines.CancellationException

/** Fail-closed executor for explicitly proposed tasks. */
class TaskOrchestrator(
    private val skills: SkillRegistry,
    private val journal: TaskExecutionJournal? = null
) {
    suspend fun execute(task: BrainTask, ownerApproved: Boolean = false): BrainTaskResult {
        if (task.id.isBlank()) return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task ID is empty.")
        if (task.instruction.isBlank()) return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task instruction is empty.")
        if (task.instruction.length > MAX_INSTRUCTION_CHARS) {
            return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task instruction exceeds the supported size limit.")
        }

        val approvalRequired = task.requiresApproval || ActionRiskPolicy.decision(task.actionKind).required
        if (approvalRequired && !ownerApproved) {
            val result = BrainTaskResult(task.id, TaskStatus.NEEDS_APPROVAL, "Owner approval is required before execution.")
            persistBestEffort(task, result)
            return result
        }

        val skill = skills.find(task.skillId)
        if (skill == null) {
            val result = BrainTaskResult(task.id, TaskStatus.BLOCKED, "Requested skill is not registered.")
            persistBestEffort(task, result)
            return result
        }

        // Persist RUNNING before invoking a skill. If this fails, do not execute untracked work.
        try {
            journal?.record(task, TaskStatus.RUNNING, "Execution started; recovery requires owner review.")
        } catch (error: Exception) {
            return BrainTaskResult(task.id, TaskStatus.BLOCKED,
                "Task was not executed because its encrypted recovery checkpoint could not be saved.")
        }

        return try {
            val execution = skill.execute(task)
            execution.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
            }
            val result = execution.fold(
                onSuccess = { BrainTaskResult(task.id, TaskStatus.SUCCEEDED, it) },
                onFailure = { BrainTaskResult(task.id, TaskStatus.FAILED, it.message ?: "Skill execution failed.") }
            )
            persistBestEffort(task, result)
            result
        } catch (cancelled: CancellationException) {
            persistBestEffort(task, BrainTaskResult(task.id, TaskStatus.FAILED,
                "Task was cancelled. It will not be automatically resumed."))
            throw cancelled
        } catch (error: Exception) {
            val result = BrainTaskResult(task.id, TaskStatus.FAILED, error.message ?: "Unexpected skill error.")
            persistBestEffort(task, result)
            result
        }
    }

    private fun persistBestEffort(task: BrainTask, result: BrainTaskResult) {
        runCatching { journal?.record(task, result.status, result.message) }
    }

    private companion object { const val MAX_INSTRUCTION_CHARS = 16_000 }
}
