package com.deadshot.ai.core.brain

import com.deadshot.ai.core.knowledge.LocalKnowledgeContextProvider
import kotlinx.coroutines.CancellationException

/**
 * Enriches requests with a bounded local catalogue lookup before routing.
 * All lookup work is offline and the provider's locality/privacy attributes are preserved.
 */
class KnowledgeAugmentingProvider(
    private val delegate: ModelProvider,
    private val knowledge: LocalKnowledgeContextProvider
) : ModelProvider {
    override val id: String get() = delegate.id
    override val supportsPersonalData: Boolean get() = delegate.supportsPersonalData
    override val supportsImages: Boolean get() = delegate.supportsImages
    override val isLocal: Boolean get() = delegate.isLocal
    override val isReady: Boolean get() = delegate.isReady

    override suspend fun generate(request: ModelRequest): Result<ModelResponse> {
        val context = try {
            knowledge.contextFor(request.prompt)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ""
        }
        val remaining = (MAX_PROMPT_CHARS - request.prompt.length - 2).coerceAtLeast(0)
        val boundedContext = context.take(remaining)
        val enriched = if (boundedContext.isBlank()) request else request.copy(
            prompt = "$boundedContext\n\n${request.prompt}"
        )
        return delegate.generate(enriched)
    }

    private companion object {
        const val MAX_PROMPT_CHARS = 6_000
    }
}
