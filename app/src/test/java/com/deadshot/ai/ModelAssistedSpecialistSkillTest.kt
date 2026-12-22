package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.ModelAssistedSpecialistSkill
import com.deadshot.ai.core.skills.SkillConcurrencyMode
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelAssistedSpecialistSkillTest {
    @Test
    fun executesTextOnlyAndPreservesSensitivity() = runBlocking {
        var captured: ModelRequest? = null
        val profile = ProfessionalSkillCatalog.find("documentary_scriptwriter")!!
        val adapter = ModelAssistedSpecialistSkill(profile) { request ->
            captured = request
            Result.success(ModelResponse("Draft with unsupported facts marked for research.", "test-provider"))
        }
        val output = adapter.execute(
            BrainTask(
                id = "workflow.script",
                instruction = "Write a provisional documentary script.",
                skillId = profile.id,
                actionKind = ActionKind.CREATE_LOCAL_DRAFT,
                sensitivity = DataSensitivity.PUBLIC
            )
        ).getOrThrow()
        assertEquals(DataSensitivity.PUBLIC, captured?.sensitivity)
        assertTrue(output.contains("MODEL-ASSISTED TEXT ARTEFACT"))
        assertTrue(output.contains("unsupported facts marked"))
    }


    @Test
    fun modelAssistedAdapterStaysSerialOnTheSinglePhoneInferenceEngine() {
        val profile = ProfessionalSkillCatalog.find("documentary_story_architect")!!
        val adapter = ModelAssistedSpecialistSkill(profile) { request ->
            Result.success(ModelResponse("Advisory text only.", "test-provider"))
        }
        assertEquals(SkillConcurrencyMode.SERIAL_ONLY, adapter.concurrencyMode)
    }

    @Test
    fun cancellationPropagates() = runBlocking {
        val profile = ProfessionalSkillCatalog.find("documentary_story_architect")!!
        val adapter = ModelAssistedSpecialistSkill(profile) {
            throw CancellationException("cancelled by owner")
        }
        try {
            adapter.execute(BrainTask("workflow.story", "Outline story", profile.id))
            throw AssertionError("Cancellation should propagate.")
        } catch (cancelled: CancellationException) {
            assertEquals("cancelled by owner", cancelled.message)
        }
    }
}
