package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import com.deadshot.ai.core.media.CreatorClaimReviewStatus
import com.deadshot.ai.core.media.CreatorResearchEvidenceLedger
import com.deadshot.ai.core.research.OpenScholarlyResearchRepository
import com.deadshot.ai.core.skills.OpenScholarlyResearchSkill
import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OpenScholarlyResearchSkillTest {
    @Test
    fun researchSkillUsesLiveSourceRecordsForPublicOwnerTopic() = runBlocking {
        var capturedPrompt = ""
        val profile = ProfessionalSkillCatalog.find("research_verification")!!
        val repo = OpenScholarlyResearchRepository { url ->
            if (url.startsWith("https://api.crossref.org/")) {
                JSONObject("""{"message":{"items":[{"DOI":"10.1000/test","title":["Research title"],"published":{"date-parts":[[2024]]},"abstract":"Venus has an atmosphere composed mostly of carbon dioxide."}]}}""")
            } else {
                JSONObject("""{"resultList":{"result":[]}}""")
            }
        }
        val projectsRoot = Files.createTempDirectory("deadshot-research-skill-").toFile()
        val skill = OpenScholarlyResearchSkill(profile, repo, projectsRoot) { request ->
            capturedPrompt = request.prompt
            assertEquals(DataSensitivity.PUBLIC, request.sensitivity)
            Result.success(
                ModelResponse(
                    """{"summary":"Venus has a dense atmosphere.","claims":[{"claimText":"Venus has an atmosphere composed mostly of carbon dioxide.","sourceIndex":1,"supportingExcerpt":"Venus has an atmosphere composed mostly of carbon dioxide."}]}""",
                    "test-provider"
                )
            )
        }

        val result = skill.execute(
            BrainTask(
                id = "public.research",
                instruction = "WORKFLOW: venusproject01\nBuild a traceable research ledger.\nOWNER-SELECTED TOPIC: Venus atmosphere",
                skillId = profile.id,
                sensitivity = DataSensitivity.PUBLIC
            )
        ).getOrThrow()

        assertTrue(capturedPrompt.contains("Research title"))
        assertTrue(result.contains("https://doi.org/10.1000/test"))
        assertTrue(result.contains("NOT GENERAL-WEB OR INDEPENDENT FACT VERIFICATION"))
        assertTrue(result.contains("PENDING_EVIDENCE_CLAIM_IDS: clm_"))
        val ledger = CreatorResearchEvidenceLedger(File(projectsRoot, "venusproject01"))
        val saved = ledger.listRecords().single()
        assertEquals(CreatorClaimReviewStatus.PENDING, saved.status)
        assertTrue(ledger.verifiedClaimIds().isEmpty())
        projectsRoot.deleteRecursively()
        Unit
    }

    @Test
    fun privateResearchFailsClosedWithoutCallingModel() = runBlocking {
        var modelCalled = false
        val profile = ProfessionalSkillCatalog.find("research_verification")!!
        val projectsRoot = Files.createTempDirectory("deadshot-private-research-").toFile()
        val skill = OpenScholarlyResearchSkill(
            profile,
            OpenScholarlyResearchRepository { JSONObject() },
            projectsRoot
        ) {
            modelCalled = true
            Result.success(ModelResponse("should not run", "test-provider"))
        }

        val result = skill.execute(
            BrainTask("private.research", "OWNER-SELECTED TOPIC: private medical topic",
                profile.id, sensitivity = DataSensitivity.PERSONAL)
        )

        assertTrue(result.isFailure)
        assertTrue(!modelCalled)
        projectsRoot.deleteRecursively()
        Unit
    }
}
