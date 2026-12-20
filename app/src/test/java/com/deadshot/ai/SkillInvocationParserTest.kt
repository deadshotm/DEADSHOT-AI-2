package com.deadshot.ai

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.brain.TaskOrchestrator
import com.deadshot.ai.core.brain.TaskStatus
import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.skills.DeadshotSkill
import com.deadshot.ai.core.skills.SkillInvocationParser
import com.deadshot.ai.core.skills.SkillRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillInvocationParserTest {
    @Test
    fun plainAssistantTextDoesNotCreateAToolTask() {
        val parsed = SkillInvocationParser.parse("Here is the answer.", registry())
        assertEquals("Here is the answer.", parsed.visibleText)
        assertNull(parsed.task)
        assertNull(parsed.warning)
    }

    @Test
    fun onlyAllowlistedRegisteredReadOnlyToolCanBeParsed() {
        val parsed = SkillInvocationParser.parse(
            """I will check the local catalogue.
                |<DEADSHOT_TOOL_CALL>{"skill_id":"local_capability_catalog_search","instruction":"video editor"}</DEADSHOT_TOOL_CALL>
            """.trimMargin(),
            registry()
        )
        assertNotNull(parsed.task)
        assertEquals("video editor", parsed.task?.instruction)
        assertEquals(ActionKind.READ_LOCAL_FILE, parsed.task?.actionKind)
        assertFalse(parsed.task?.requiresApproval ?: true)
        assertFalse(parsed.visibleText.contains("DEADSHOT_TOOL_CALL"))
        assertNull(parsed.warning)
    }

    @Test
    fun unknownSkillIsRejected() {
        val parsed = SkillInvocationParser.parse(
            """<DEADSHOT_TOOL_CALL>{"skill_id":"shell_exec","instruction":"run command"}</DEADSHOT_TOOL_CALL>""",
            registry()
        )
        assertNull(parsed.task)
        assertTrue(parsed.warning?.contains("allowlist") == true)
    }

    @Test
    fun unregisteredReadOnlySkillIsRejected() {
        val parsed = SkillInvocationParser.parse(
            """<DEADSHOT_TOOL_CALL>{"skill_id":"local_capability_catalog_search","instruction":"find skills"}</DEADSHOT_TOOL_CALL>""",
            SkillRegistry()
        )
        assertNull(parsed.task)
        assertTrue(parsed.warning?.contains("not in the read-only") == true)
    }

    @Test
    fun repeatedToolCallsAreRejected() {
        val block = """<DEADSHOT_TOOL_CALL>{"skill_id":"local_capability_catalog_search","instruction":"one"}</DEADSHOT_TOOL_CALL>"""
        val parsed = SkillInvocationParser.parse("$block\n$block", registry())
        assertNull(parsed.task)
        assertTrue(parsed.warning?.contains("repeated") == true)
    }

    @Test
    fun extraFieldsAreRejected() {
        val parsed = SkillInvocationParser.parse(
            """<DEADSHOT_TOOL_CALL>{"skill_id":"local_capability_catalog_search","instruction":"search","command":"rm -rf"}</DEADSHOT_TOOL_CALL>""",
            registry()
        )
        assertNull(parsed.task)
        assertTrue(parsed.warning?.contains("unsupported fields") == true)
    }

    @Test
    fun parsedTaskExecutesOnlyTheRegisteredReadOnlySkill() = runBlocking {
        var executed = false
        val registry = registry {
            executed = true
            Result.success("catalogue result")
        }
        val parsed = SkillInvocationParser.parse(
            """<DEADSHOT_TOOL_CALL>{"skill_id":"local_capability_catalog_search","instruction":"sound designer"}</DEADSHOT_TOOL_CALL>""",
            registry
        )
        val task = requireNotNull(parsed.task)
        val result = TaskOrchestrator(registry).execute(task)
        assertTrue(executed)
        assertEquals(TaskStatus.SUCCEEDED, result.status)
        assertEquals("catalogue result", result.message)
    }

    private fun registry(
        action: suspend () -> Result<String> = { Result.success("catalogue") }
    ): SkillRegistry = SkillRegistry().apply {
        register(object : DeadshotSkill {
            override val id = SkillInvocationParser.READ_ONLY_SKILL_ID
            override val displayName = "Local capability catalogue lookup"
            override suspend fun execute(task: BrainTask): Result<String> = action()
        })
    }
}
