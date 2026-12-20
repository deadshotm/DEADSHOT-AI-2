package com.deadshot.ai.core.brain

import com.deadshot.ai.core.domain.ActionRiskPolicy
import com.deadshot.ai.core.skills.SkillRegistry
import kotlinx.coroutines.CancellationException

/**
 * Fail-closed executor for explicitly proposed tasks.
 * It does not invent permissions or execute unregistered skills.
 */
class TaskOrchestrator(private val skills: SkillRegistry) {
    suspend fun execute(task: BrainTask, ownerApproved: Boolean = false): BrainTaskResult {
        if (task.id.isBlank()) {
            return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task ID is empty.")
        }
        if (task.instruction.isBlank()) {
            return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task instruction is empty.")
        }
        if (task.instruction.length > MAX_INSTRUCTION_CHARS) {
            return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Task instruction exceeds the supported size limit.")
        }

        // A model cannot grant itself permission by claiming approval in task text.
        val approvalRequired = task.requiresApproval || ActionRiskPolicy.decision(task.actionKind).required
        if (approvalRequired && !ownerApproved) {
            return BrainTaskResult(task.id, TaskStatus.NEEDS_APPROVAL, "Owner approval is required before execution.")
        }

        val skill = skills.find(task.skillId)
            ?: return BrainTaskResult(task.id, TaskStatus.BLOCKED, "Requested skill is not registered.")

        return try {
            val execution = skill.execute(task)
            execution.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
            }
            execution.fold(
                onSuccess = { BrainTaskResult(task.id, TaskStatus.SUCCEEDED, it) },
                onFailure = { BrainTaskResult(task.id, TaskStatus.FAILED, it.message ?: "Skill execution failed.") }
            )
        } catch (cancelled: CancellationException) {
            // Cancellation must stop the task rather than become an ordinary task failure.
            throw cancelled
        } catch (error: Exception) {
            BrainTaskResult(task.id, TaskStatus.FAILED, error.message ?: "Unexpected skill error.")
        }
    }

    private companion object {
        const val MAX_INSTRUCTION_CHARS = 16_000
    }
}
