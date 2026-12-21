package com.deadshot.ai.core.brain

import com.deadshot.ai.core.domain.ActionKind
import com.deadshot.ai.core.domain.ActionRisk

enum class TaskStatus { QUEUED, NEEDS_APPROVAL, RUNNING, SUCCEEDED, FAILED, BLOCKED }

data class BrainTask(
    val id: String,
    val instruction: String,
    val skillId: String,
    val actionKind: ActionKind = ActionKind.UNKNOWN,
    val requiresApproval: Boolean = false,
    val sensitivity: DataSensitivity = DataSensitivity.PERSONAL
)

data class BrainTaskResult(
    val taskId: String,
    val status: TaskStatus,
    val message: String
)

enum class DataSensitivity { PUBLIC, PERSONAL, CONFIDENTIAL }

/** One owner-approved, bounded image attached to a single in-memory request. */
data class ModelImage(val mimeType: String, val bytes: ByteArray) {
    init {
        require(mimeType == "image/jpeg") { "Only compressed JPEG images are supported." }
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "Image payload exceeds the mobile safety limit." }
    }
    companion object { const val MAX_BYTES: Int = 2 * 1024 * 1024 }
}

enum class ProviderMode { AUTO, LOCAL_ONLY, CLOUD_ONLY }

data class ModelRequest(
    val prompt: String,
    val sensitivity: DataSensitivity = DataSensitivity.PERSONAL,
    val image: ModelImage? = null,
    /** Explicit provider boundary for owner-approved local-only or cloud-only operations. */
    val providerMode: ProviderMode = ProviderMode.AUTO
)

data class PendingSkillApproval(
    val id: String,
    val skillId: String,
    val skillName: String,
    val instruction: String,
    val actionKind: ActionKind,
    val risk: ActionRisk,
    val reason: String
)

data class ModelResponse(
    val text: String,
    val providerId: String,
    val pendingApprovals: List<PendingSkillApproval> = emptyList()
)

sealed class ModelRouteResult {
    data class Available(val provider: ModelProvider) : ModelRouteResult()
    data class Unavailable(val reason: String) : ModelRouteResult()
}

interface ModelProvider {
    val id: String
    val supportsPersonalData: Boolean

    /** True only when the provider can genuinely interpret attached image bytes. */
    val supportsImages: Boolean get() = false

    /** True only when inference stays on this Android device. */
    val isLocal: Boolean get() = false

    /** Dynamic readiness: a local provider is available only while a model is loaded. */
    val isReady: Boolean get() = true

    suspend fun generate(request: ModelRequest): Result<ModelResponse>

    /** Emits response chunks as they arrive. Providers without native streaming use a one-shot fallback. */
    suspend fun generateStreaming(
        request: ModelRequest,
        onChunk: suspend (String) -> Unit
    ): Result<ModelResponse> {
        val result = generate(request)
        result.getOrNull()?.text?.takeIf { it.isNotEmpty() }?.let { onChunk(it) }
        return result
    }
}
