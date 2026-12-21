package com.deadshot.ai.core.workflow

import com.deadshot.ai.core.domain.ActionRisk
import com.deadshot.ai.core.domain.ActionRiskPolicy
import com.deadshot.ai.core.skills.SkillConcurrencyMode
import com.deadshot.ai.core.skills.SkillRegistry

/**
 * Selects the next runnable agent batch from the current dependency frontier.
 *
 * Only adapters that explicitly declare PARALLEL_SAFE and routine reversible
 * actions may share a batch. A skill is never scheduled twice in one batch.
 * All model-backed/stateful adapters stay serial unless they opt in after review.
 */
class DynamicAgentScheduler(
    private val maxParallelAgents: Int = DEFAULT_MAX_PARALLEL_AGENTS
) {
    init {
        require(maxParallelAgents in 1..MAX_PARALLEL_AGENTS) {
            "Parallel agent limit must be between 1 and $MAX_PARALLEL_AGENTS for the mobile runtime."
        }
    }

    fun nextBatch(
        readySteps: List<WorkflowStepSpec>,
        skillRegistry: SkillRegistry
    ): List<WorkflowStepSpec> {
        if (readySteps.isEmpty()) return emptyList()

        val parallelSafe = readySteps.filter { step ->
            ActionRiskPolicy.classify(step.actionKind) == ActionRisk.ROUTINE_REVERSIBLE &&
                skillRegistry.find(step.skillId)?.concurrencyMode == SkillConcurrencyMode.PARALLEL_SAFE
        }

        if (parallelSafe.isEmpty()) return listOf(readySteps.first())

        // One live invocation per specialist role prevents concurrent writes to
        // the same adapter-owned state, even when multiple plan steps are ready.
        return parallelSafe.distinctBy { it.skillId }.take(maxParallelAgents)
    }

    companion object {
        const val DEFAULT_MAX_PARALLEL_AGENTS = 2
        const val MAX_PARALLEL_AGENTS = 2
    }
}
