package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse

/**
 * Registers only the backend text/planning adapters whose readiness was explicitly
 * assigned by the application composition root. This never upgrades a profile to
 * production-engine or device-verified readiness.
 */
object ProfessionalSkillRegistrar {
    fun registerModelAssistedTextAdapters(
        registry: SkillRegistry,
        profiles: List<ProfessionalSkillProfile>,
        generate: suspend (ModelRequest) -> Result<ModelResponse>,
        excludedSkillIds: Set<String> = emptySet()
    ) {
        profiles
            .filter { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY && it.id !in excludedSkillIds }
            .forEach { profile ->
                registry.register(ModelAssistedSpecialistSkill(profile, generate))
            }
    }
}
