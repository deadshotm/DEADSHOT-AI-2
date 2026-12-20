package com.deadshot.ai.core.providers

import com.deadshot.ai.core.brain.ModelProvider
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import kotlinx.coroutines.CancellationException

/** Runs the prompt on the imported GGUF model without network access. */
class LocalLlamaProvider(
    private val runtime: LocalLlamaRuntime
) : ModelProvider {
    override val id: String = "local-llama.cpp"
    override val isLocal: Boolean = true
    override val supportsPersonalData: Boolean = true
    override val supportsImages: Boolean
        get() = runtime.isQwen35VisionInstalled
    override val isReady: Boolean
        get() = runtime.isQwen35Loaded

    override suspend fun generate(request: ModelRequest): Result<ModelResponse> {
        return try {
            require(isReady) { "Load Qwen3.5-2B before using the local Master Brain." }
            val answer = request.image?.let { image ->
                runtime.analyzeImageBytes(image.bytes, request.prompt)
            } ?: runtime.generate(request.prompt)
            require(answer.isNotBlank()) { "The local model returned an empty response." }
            Result.success(ModelResponse(answer, id))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
