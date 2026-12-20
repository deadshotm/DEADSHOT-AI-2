package com.deadshot.ai

import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.workflow.WorkflowPlanParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowPlanParserTest {
    private val allowed = setOf("research_verification", "documentary_scriptwriter")

    @Test
    fun parsesAValidPlan() {
        val raw = """I will prepare the production sequence.
            |<DEADSHOT_WORKFLOW_PLAN>{"workflow_id":"creator-001","title":"Venus documentary","steps":[{"id":"research","skill_id":"research_verification","instruction":"Verify the topic","depends_on":[],"action_kind":"CREATE_LOCAL_DRAFT"},{"id":"script","skill_id":"documentary_scriptwriter","instruction":"Write the script","depends_on":["research"],"action_kind":"CREATE_LOCAL_DRAFT"}]}</DEADSHOT_WORKFLOW_PLAN>
        """.trimMargin()
        val parsed = WorkflowPlanParser.parse(raw, allowed)
        assertEquals(2, parsed.plan?.steps?.size)
        assertEquals(ActionKind.CREATE_LOCAL_DRAFT, parsed.plan?.steps?.first()?.actionKind)
        assertFalse(parsed.visibleText.contains("DEADSHOT_WORKFLOW_PLAN"))
    }

    @Test
    fun rejectsUnknownSkillIds() {
        val raw = """<DEADSHOT_WORKFLOW_PLAN>{"workflow_id":"creator-001","title":"Bad","steps":[{"id":"one","skill_id":"shell_exec","instruction":"do","depends_on":[],"action_kind":"CREATE_LOCAL_DRAFT"}]}</DEADSHOT_WORKFLOW_PLAN>"""
        val parsed = WorkflowPlanParser.parse(raw, allowed)
        assertNull(parsed.plan)
        assertTrue(parsed.warning?.contains("unknown specialist") == true)
    }

    @Test
    fun rejectsCycles() {
        val raw = """<DEADSHOT_WORKFLOW_PLAN>{"workflow_id":"creator-001","title":"Cycle","steps":[{"id":"one","skill_id":"research_verification","instruction":"one","depends_on":["two"],"action_kind":"CREATE_LOCAL_DRAFT"},{"id":"two","skill_id":"documentary_scriptwriter","instruction":"two","depends_on":["one"],"action_kind":"CREATE_LOCAL_DRAFT"}]}</DEADSHOT_WORKFLOW_PLAN>"""
        val parsed = WorkflowPlanParser.parse(raw, allowed)
        assertNull(parsed.plan)
        assertTrue(parsed.warning?.contains("cycle") == true)
    }

    @Test
    fun rejectsArbitraryFieldsAndUnsupportedActionKinds() {
        val extra = """<DEADSHOT_WORKFLOW_PLAN>{"workflow_id":"creator-001","title":"Bad","steps":[{"id":"one","skill_id":"research_verification","instruction":"one","depends_on":[],"action_kind":"CREATE_LOCAL_DRAFT","command":"arbitrary shell"}]}</DEADSHOT_WORKFLOW_PLAN>"""
        val parsedExtra = WorkflowPlanParser.parse(extra, allowed)
        assertNull(parsedExtra.plan)
        assertTrue(parsedExtra.warning?.contains("unsupported fields") == true)
        val action = """<DEADSHOT_WORKFLOW_PLAN>{"workflow_id":"creator-001","title":"Bad","steps":[{"id":"one","skill_id":"research_verification","instruction":"one","depends_on":[],"action_kind":"SHELL_EXEC"}]}</DEADSHOT_WORKFLOW_PLAN>"""
        assertNull(WorkflowPlanParser.parse(action, allowed).plan)
    }
}
