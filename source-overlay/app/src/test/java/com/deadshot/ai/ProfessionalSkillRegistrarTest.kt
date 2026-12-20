package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.brain.TaskStatus
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.skills.ProfessionalSkillRegistrar
import com.deadshot.ai.core.skills.SkillReadiness
import com.deadshot.ai.core.skills.SkillRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class ProfessionalSkillRegistrarTest {
    @Test
    fun everyConfiguredBackendSpecialistIsRegisteredWithoutProductionUpgrade() {
        val profiles = ProfessionalSkillCatalog.all().map {
            it.copy(readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY)
        }
        val registry = SkillRegistry()
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = registry,
            profiles = profiles,
            generate = { Result.success(ModelResponse("text plan only", "test-provider")) }
        )
        assertEquals(16, profiles.size)
        assertEquals(profiles.map { it.id }.toSet(), registry.all().map { it.id }.toSet())
        assertTrue(profiles.all { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY })
    }

    @Test
    fun masterBrainCanInvokeEveryRegisteredSpecialistWithoutExternalEngineClaims() = runBlocking {
        val profiles = ProfessionalSkillCatalog.all().map {
            it.copy(readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY)
        }
        val registry = SkillRegistry()
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = registry,
            profiles = profiles,
            generate = { Result.success(ModelResponse("Prepared a bounded text artefact.", "test-provider")) }
        )
        val executor = TaskOrchestrator(registry)
        profiles.forEach { profile ->
            val result = executor.execute(
                BrainTask(
                    id = "test-" + profile.id,
                    instruction = "Prepare a text-only planning artefact for testing.",
                    skillId = profile.id,
                    actionKind = ActionKind.CREATE_LOCAL_DRAFT
                )
            )
            assertEquals(profile.id, TaskStatus.SUCCEEDED, result.status)
            assertTrue(result.message.contains("MODEL-ASSISTED TEXT ARTEFACT"))
            assertTrue(result.message.contains("NOT A PRODUCTION MEDIA RENDER"))
        }
    }

    @Test
    fun excludedSpecialistsCanBeSuppliedByDedicatedBackendEngines() {
        val profiles = ProfessionalSkillCatalog.all().map {
            it.copy(readiness = SkillReadiness.MODEL_ASSISTED_TEXT_ONLY)
        }
        val registry = SkillRegistry()
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = registry,
            profiles = profiles,
            generate = { Result.success(ModelResponse("text plan only", "test-provider")) },
            excludedSkillIds = setOf("research_verification")
        )

        assertEquals(15, registry.all().size)
        assertTrue(registry.find("research_verification") == null)
        assertTrue(registry.find("documentary_scriptwriter") != null)
    }

    @Test
    fun specifiedOnlyProfilesAreNotRegisteredAsExecutableAdapters() {
        val registry = SkillRegistry()
        ProfessionalSkillRegistrar.registerModelAssistedTextAdapters(
            registry = registry,
            profiles = ProfessionalSkillCatalog.all(),
            generate = { _: ModelRequest -> Result.success(ModelResponse("text", "test-provider")) }
        )
        assertTrue(registry.all().isEmpty())
    }
}
