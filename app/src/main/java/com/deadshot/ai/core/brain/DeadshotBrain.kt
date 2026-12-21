package com.deadshot.ai.core.brain

import com.deadshot.ai.core.skills.SkillRegistry
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.skills.ProfessionalSkillProfile
import com.deadshot.ai.core.workflow.WorkflowOrchestrator
import kotlinx.coroutines.CancellationException

/** Shared composition root for chat, skills and task orchestration. */
class DeadshotBrain(
    val skillRegistry: SkillRegistry = SkillRegistry(),
    val modelRouter: ModelRouter = ModelRouter(),
    val professionalSkillProfiles: List<ProfessionalSkillProfile> = ProfessionalSkillCatalog.all(),
    taskJournal: TaskExecutionJournal? = null
) {
    val taskOrchestrator: TaskOrchestrator = TaskOrchestrator(skillRegistry, taskJournal)
    val workflowOrchestrator = WorkflowOrchestrator(
        taskOrchestrator = taskOrchestrator,
        skillRegistry = skillRegistry,
        profiles = professionalSkillProfiles
    )

    fun health(): BrainHealth {
        val ids = modelRouter.configuredProviderIds()
        return BrainHealth(
            registeredSkills = skillRegistry.all().size,
            configuredModelProviders = ids,
            canGenerateModelResponses = modelRouter.hasReadyProvider(),
            localModelReady = modelRouter.hasReadyLocalProvider(),
            optionalOnlineModelReady = modelRouter.hasReadyOnlineProvider()
        )
    }


    /**
     * Stream provider output to the UI. Provider fallback is allowed only before
     * the first chunk; switching providers mid-answer would duplicate or corrupt text.
     */
    suspend fun generateStreaming(
        request: ModelRequest,
        onChunk: suspend (String) -> Unit
    ): Result<ModelResponse> {
        val candidates = modelRouter.candidates(request)
        if (candidates.isEmpty()) {
            val unavailable = modelRouter.route(request) as? ModelRouteResult.Unavailable
            return Result.failure(IllegalStateException(
                unavailable?.reason ?: "No provider is permitted to process this request."
            ))
        }
        var lastFailure: Exception? = null
        var emitted = false
        for (provider in candidates) {
            try {
                val response = provider.generateStreaming(request) { chunk ->
                    if (chunk.isNotEmpty()) {
                        emitted = true
                        onChunk(chunk)
                    }
                }.getOrThrow()
                require(response.text.isNotBlank()) { "The model returned an empty response." }
                require(response.providerId == provider.id) { "The model provider returned an unexpected provider identity." }
                return Result.success(response)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastFailure = error
                if (emitted) break
            }
        }
        return Result.failure(IllegalStateException(
            formatProviderFailure(candidates.map { it.id }),
            lastFailure
        ))
    }

    suspend fun generate(request: ModelRequest): Result<ModelResponse> {
        val candidates = modelRouter.candidates(request)
        if (candidates.isEmpty()) {
            val unavailable = modelRouter.route(request) as? ModelRouteResult.Unavailable
            return Result.failure(IllegalStateException(
                unavailable?.reason ?: "No provider is permitted to process this request."
            ))
        }
        var lastFailure: Exception? = null
        for (provider in candidates) {
            try {
                val response = provider.generate(request).getOrThrow()
                require(response.text.isNotBlank()) { "The model returned an empty response." }
                require(response.providerId == provider.id) { "The model provider returned an unexpected provider identity." }
                return Result.success(response)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        return Result.failure(IllegalStateException(
            formatProviderFailure(candidates.map { it.id }),
            lastFailure
        ))
    }
}

data class BrainHealth(
    val registeredSkills: Int,
    val configuredModelProviders: List<String>,
    val canGenerateModelResponses: Boolean,
    val localModelReady: Boolean,
    val optionalOnlineModelReady: Boolean
)

/** Stable provider failure detail for diagnostics and regression tests. */
internal fun formatProviderFailure(providerIds: List<String>): String =
    "All eligible AI providers failed: ${providerIds.joinToString { it }}."
