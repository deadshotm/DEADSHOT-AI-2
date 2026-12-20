package com.deadshot.ai.core.workflow

import com.deadshot.ai.core.domain.ActionKind
import org.json.JSONArray
import org.json.JSONObject

data class ParsedWorkflowPlan(
    val visibleText: String,
    val plan: WorkflowPlan? = null,
    val warning: String? = null
)

/** Strict JSON boundary between untrusted model planning and host execution. */
object WorkflowPlanParser {
    const val START = "<DEADSHOT_WORKFLOW_PLAN>"
    const val END = "</DEADSHOT_WORKFLOW_PLAN>"
    private const val MAX_JSON_CHARS = 16_000
    private const val MAX_STEPS = 20

    fun parse(raw: String, allowedSkillIds: Set<String>): ParsedWorkflowPlan {
        val startCount = raw.windowed(START.length).count { it == START }
        val endCount = raw.windowed(END.length).count { it == END }
        if (startCount == 0 && endCount == 0) return ParsedWorkflowPlan(raw.trim())
        val start = raw.indexOf(START)
        val end = raw.indexOf(END)
        val visible = when {
            start < 0 -> raw.replace(END, "").trim()
            end < start -> raw.substring(0, start).trim()
            else -> (raw.substring(0, start) + raw.substring(end + END.length)).trim()
        }
        fun reject(reason: String) = ParsedWorkflowPlan(
            visibleText = visible,
            warning = reason
        )
        if (startCount != 1 || endCount != 1 || start < 0 || end < start + START.length) {
            return reject("Malformed or repeated workflow markers. No workflow was executed.")
        }
        val jsonText = raw.substring(start + START.length, end).trim()
        if (jsonText.isBlank() || jsonText.length > MAX_JSON_CHARS) {
            return reject("Workflow JSON is empty or exceeds its size limit. No workflow was executed.")
        }
        val json = try { JSONObject(jsonText) } catch (_: Exception) {
            return reject("Workflow plan is not valid JSON. No workflow was executed.")
        }
        if (keys(json) != setOf("workflow_id", "title", "steps")) {
            return reject("Workflow plan contains unsupported top-level fields.")
        }
        val id = json.optString("workflow_id").trim()
        val title = json.optString("title").trim()
        if (!id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) return reject("Workflow ID is invalid.")
        if (title.isBlank() || title.length > 160) return reject("Workflow title is empty or too long.")
        val array = json.optJSONArray("steps") ?: return reject("Workflow steps must be an array.")
        if (array.length() !in 1..MAX_STEPS) return reject("Workflow step count is outside the allowed range.")
        val steps = mutableListOf<WorkflowStepSpec>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: return reject("Workflow step $index is not an object.")
            if (keys(item) != setOf("id", "skill_id", "instruction", "depends_on", "action_kind")) {
                return reject("Workflow step $index contains unsupported fields.")
            }
            val stepId = item.optString("id").trim()
            val skillId = item.optString("skill_id").trim()
            val instruction = item.optString("instruction").trim()
            if (!stepId.matches(Regex("[A-Za-z0-9._-]{1,64}"))) return reject("Workflow step $index has an invalid ID.")
            if (skillId !in allowedSkillIds) return reject("Workflow step $stepId selected an unknown specialist ID.")
            if (instruction.isBlank() || instruction.length > 3_000) return reject("Workflow step $stepId has an invalid instruction.")
            val dependencies = item.optJSONArray("depends_on") ?: return reject("Workflow step $stepId must declare depends_on.")
            if (dependencies.length() > MAX_STEPS) return reject("Workflow step $stepId has too many dependencies.")
            val dependencyIds = parseStrings(dependencies) ?: return reject("Workflow step $stepId has invalid dependencies.")
            val actionName = item.optString("action_kind").trim()
            val actionKind = runCatching { ActionKind.valueOf(actionName) }.getOrNull()
                ?: return reject("Workflow step $stepId uses an unsupported action kind.")
            steps += WorkflowStepSpec(stepId, skillId, instruction, dependencyIds, actionKind)
        }
        val plan = WorkflowPlan(id, title, steps)
        // Run full graph and duplicate validation before the caller can pass the plan to an executor.
        val ids = steps.map { it.id }
        if (ids.size != ids.toSet().size) return reject("Workflow contains duplicate step IDs.")
        val known = ids.toSet()
        for (step in steps) {
            if (step.dependsOn.distinct().size != step.dependsOn.size) return reject("Workflow step ${step.id} repeats a dependency.")
            if (step.dependsOn.any { it !in known || it == step.id }) return reject("Workflow step ${step.id} has an unknown or self dependency.")
        }
        val ordered = mutableSetOf<String>()
        val remaining = steps.toMutableList()
        while (remaining.isNotEmpty()) {
            val ready = remaining.filter { it.dependsOn.all { dep -> dep in ordered } }
            if (ready.isEmpty()) return reject("Workflow dependency graph contains a cycle.")
            ready.forEach { ordered += it.id; remaining.remove(it) }
        }
        return ParsedWorkflowPlan(visibleText = visible, plan = plan)
    }

    private fun keys(json: JSONObject): Set<String> {
        val result = mutableSetOf<String>()
        val iterator = json.keys()
        while (iterator.hasNext()) result += iterator.next()
        return result
    }

    private fun parseStrings(array: JSONArray): List<String>? {
        val output = mutableListOf<String>()
        for (index in 0 until array.length()) {
            if (array.opt(index) !is String) return null
            val value = array.optString(index).trim()
            if (value.isBlank()) return null
            output += value
        }
        return output
    }
}
