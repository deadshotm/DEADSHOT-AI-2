package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.BrainTask

/**
 * Skills must explicitly opt in before the host can run them concurrently.
 * Model-backed, file-writing and stateful adapters remain serial by default.
 */
enum class SkillConcurrencyMode { SERIAL_ONLY, PARALLEL_SAFE }

interface DeadshotSkill {
    val id: String
    val displayName: String
    val concurrencyMode: SkillConcurrencyMode
        get() = SkillConcurrencyMode.SERIAL_ONLY

    suspend fun execute(task: BrainTask): Result<String>
}

class SkillRegistry {
    private val skills = LinkedHashMap<String, DeadshotSkill>()

    @Synchronized
    fun register(skill: DeadshotSkill) {
        require(skill.id.isNotBlank()) { "Skill id cannot be blank." }
        require(!skills.containsKey(skill.id)) { "A skill with id '${skill.id}' is already registered." }
        skills[skill.id] = skill
    }

    @Synchronized
    fun find(id: String): DeadshotSkill? = skills[id]

    @Synchronized
    fun all(): List<DeadshotSkill> = skills.values.toList()
}
