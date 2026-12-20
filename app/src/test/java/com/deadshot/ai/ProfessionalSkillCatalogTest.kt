package com.deadshot.ai

import com.deadshot.ai.core.skills.ProfessionalSkillCatalog
import com.deadshot.ai.core.skills.SkillGateEvidence
import com.deadshot.ai.core.skills.SkillGateVerdict
import com.deadshot.ai.core.skills.SkillEvidenceVerifier
import com.deadshot.ai.core.skills.SkillQualityEvaluator
import com.deadshot.ai.core.skills.SkillQualityStatus
import com.deadshot.ai.core.skills.SkillReadiness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfessionalSkillCatalogTest {
    private val validTestEvidence = SkillEvidenceVerifier { reference, gateId ->
        reference == "test://$gateId"
    }

    @Test
    fun profilesAreUniqueAndNotMisreportedAsLiveSkills() {
        val profiles = ProfessionalSkillCatalog.all()
        assertTrue(profiles.size >= 14)
        assertEquals(profiles.size, profiles.map { it.id }.toSet().size)
        assertTrue(profiles.all { it.readiness == SkillReadiness.SPECIFIED_ONLY })
    }

    @Test
    fun runtimeProfilesDistinguishTheNarrowLiveResearchConnectorFromTextOnlyRoles() {
        val profiles = ProfessionalSkillCatalog.runtimeProfiles()
        assertEquals(16, profiles.size)
        val research = profiles.single { it.id == "research_verification" }
        val voice = profiles.single { it.id == "voice_director" }
        val timeline = profiles.single { it.id == "creator_timeline_materializer" }
        val editor = profiles.single { it.id == "professional_video_editor" }
        val sound = profiles.single { it.id == "sound_designer" }
        assertEquals(SkillReadiness.INTEGRATED_NOT_DEVICE_VERIFIED, research.readiness)
        assertEquals(SkillReadiness.INTEGRATED_NOT_DEVICE_VERIFIED, voice.readiness)
        assertEquals(SkillReadiness.INTEGRATED_NOT_DEVICE_VERIFIED, timeline.readiness)
        assertEquals(SkillReadiness.INTEGRATED_NOT_DEVICE_VERIFIED, editor.readiness)
        assertEquals(SkillReadiness.ENGINE_INTEGRATION_IN_PROGRESS, sound.readiness)
        assertEquals(11, profiles.count { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY })
        assertTrue(profiles.filterNot {
            it.id in setOf(
                "research_verification", "voice_director", "creator_timeline_materializer",
                "professional_video_editor", "sound_designer"
            )
        }.all { it.readiness == SkillReadiness.MODEL_ASSISTED_TEXT_ONLY })
    }

    @Test
    fun soundAndVideoRolesHaveProductionAcceptanceGates() {
        val sound = ProfessionalSkillCatalog.find("sound_designer")
        val editor = ProfessionalSkillCatalog.find("professional_video_editor")
        assertNotNull(sound)
        assertNotNull(editor)
        assertEquals(5, sound!!.qualityGates.size)
        assertEquals(6, editor!!.qualityGates.size)
        assertTrue(sound.requiredEngines.containsAll(
            listOf("pcm_wav_mixer", "narration_peak_master", "streaming_pcm_audio_analyzer")
        ))
        assertTrue(editor.requiredEngines.containsAll(
            listOf("timeline_engine", "android_media_codec_encoder", "mp4_muxer", "independent_media_probe", "preview_approval_gate")
        ))
        assertTrue(editor.qualityGates.any { it.id == "preview_approval" })
    }

    @Test
    fun completeEvidencePasses() {
        val profile = ProfessionalSkillCatalog.find("sound_designer")!!
        val evidence = profile.qualityGates.map {
            SkillGateEvidence(it.id, SkillGateVerdict.PASS, "test://" + it.id)
        }
        val report = SkillQualityEvaluator.evaluate(profile, evidence, validTestEvidence)
        assertEquals(SkillQualityStatus.PASSED, report.status)
        assertTrue(report.mayProceed)
    }

    @Test
    fun missingRequiredGateBlocks() {
        val profile = ProfessionalSkillCatalog.find("professional_video_editor")!!
        val evidence = profile.qualityGates.drop(1).map {
            SkillGateEvidence(it.id, SkillGateVerdict.PASS, "test://" + it.id)
        }
        val report = SkillQualityEvaluator.evaluate(profile, evidence, validTestEvidence)
        assertEquals(SkillQualityStatus.BLOCKED, report.status)
        assertFalse(report.mayProceed)
        assertEquals(listOf(profile.qualityGates.first().id), report.missingRequiredGateIds)
    }

    @Test
    fun failedGateBlocksEvenWhenOthersPass() {
        val profile = ProfessionalSkillCatalog.find("documentary_quality_controller")!!
        val evidence = profile.qualityGates.mapIndexed { index, gate ->
            SkillGateEvidence(
                gate.id,
                if (index == 0) SkillGateVerdict.FAIL else SkillGateVerdict.PASS,
                "test://" + gate.id
            )
        }
        val report = SkillQualityEvaluator.evaluate(profile, evidence, validTestEvidence)
        assertEquals(SkillQualityStatus.BLOCKED, report.status)
        assertTrue(report.failedGateIds.contains(profile.qualityGates.first().id))
    }

    @Test
    fun blankEvidenceUnknownGateAndDuplicateGateCannotPass() {
        val profile = ProfessionalSkillCatalog.find("research_verification")!!
        val complete = profile.qualityGates.map {
            SkillGateEvidence(it.id, SkillGateVerdict.PASS, "test://" + it.id)
        }
        val noReference = complete.toMutableList().apply {
            this[0] = SkillGateEvidence(profile.qualityGates.first().id, SkillGateVerdict.PASS, "")
        }
        assertEquals(
            SkillQualityStatus.NEEDS_REVIEW,
            SkillQualityEvaluator.evaluate(profile, noReference, validTestEvidence).status
        )
        val unknown = complete + SkillGateEvidence("unregistered_gate", SkillGateVerdict.PASS, "test://unknown")
        assertEquals(SkillQualityStatus.BLOCKED, SkillQualityEvaluator.evaluate(profile, unknown, validTestEvidence).status)
        val duplicate = complete + complete.first()
        assertEquals(SkillQualityStatus.BLOCKED, SkillQualityEvaluator.evaluate(profile, duplicate, validTestEvidence).status)
    }

    @Test
    fun modelInventedEvidenceReferenceCannotPassWithoutHostVerification() {
        val profile = ProfessionalSkillCatalog.find("sound_designer")!!
        val evidence = profile.qualityGates.map {
            SkillGateEvidence(it.id, SkillGateVerdict.PASS, "test://invented-by-model/" + it.id)
        }
        val report = SkillQualityEvaluator.evaluate(
            profile, evidence, SkillEvidenceVerifier { _, _ -> false }
        )
        assertEquals(SkillQualityStatus.NEEDS_REVIEW, report.status)
        assertFalse(report.mayProceed)
        assertEquals(profile.qualityGates.map { it.id }.sorted(), report.invalidEvidenceIds)
    }

    @Test
    fun modelSelfRatingIsNotReproducibleEvidence() {
        val profile = ProfessionalSkillCatalog.find("documentary_scriptwriter")!!
        val evidence = profile.qualityGates.map {
            SkillGateEvidence(it.id, SkillGateVerdict.PASS, "model-self-rating")
        }
        val report = SkillQualityEvaluator.evaluate(profile, evidence, validTestEvidence)
        assertEquals(SkillQualityStatus.NEEDS_REVIEW, report.status)
        assertFalse(report.mayProceed)
    }
}
