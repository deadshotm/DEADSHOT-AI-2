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
    val professionalSkillProfiles: List<ProfessionalSkillProfile> = ProfessionalSkillCatalog.all()
) {
    val taskOrchestrator: TaskOrchestrator = TaskOrchestrator(skillRegistry)
    /** Plans and sequences registered backend skills; missing adapters fail closed. */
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
     * Tries eligible providers in preference order. Fallback may use only providers already
     * permitted by the request's sensitivity policy.
     */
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
                require(response.providerId == provider.id) {
                    "The model provider returned an unexpected provider identity."
                }
                return Result.success(response)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        return Result.failure(IllegalStateException(
            "All eligible AI providers failed: ${candidates.joinToString { it.id }}.",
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
