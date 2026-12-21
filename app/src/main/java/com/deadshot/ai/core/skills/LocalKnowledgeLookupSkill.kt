package com.deadshot.ai.core.skills

import com.deadshot.ai.core.brain.BrainTask
import com.deadshot.ai.core.knowledge.LocalKnowledgeContextProvider
import kotlinx.coroutines.CancellationException

/**
 * Read-only access to DEADSHOT's bundled capability catalogue.
 * The catalogue contains module metadata, not verified world knowledge.
 */
class LocalKnowledgeLookupSkill(
    private val knowledge: LocalKnowledgeContextProvider
) : DeadshotSkill {
    override val id: String = "local_capability_catalog_search"
    override val displayName: String = "Local capability catalogue lookup"
    override val concurrencyMode: SkillConcurrencyMode = SkillConcurrencyMode.PARALLEL_SAFE

    override suspend fun execute(task: BrainTask): Result<String> = try {
        val query = task.instruction.trim().take(MAX_QUERY_CHARS)
        require(query.isNotBlank()) { "A non-empty catalogue search query is required." }
        val result = knowledge.contextFor(query)
        Result.success(result.ifBlank {
            "No matching capability metadata was found. The local catalogue is not a factual knowledge base."
        })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private companion object {
        const val MAX_QUERY_CHARS = 800
    }
}
