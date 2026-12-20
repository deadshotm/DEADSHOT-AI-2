package com.deadshot.ai.core.brain

/**
 * Privacy-aware routing. Local models can process personal and confidential data.
 * Cloud providers can process public data and only explicitly opted-in personal data.
 */
class ModelRouter(providers: List<ModelProvider> = emptyList()) {
    @Volatile
    private var providers: List<ModelProvider> = providers.toList()

    @Synchronized
    fun replaceProviders(next: List<ModelProvider>) {
        require(next.map { it.id }.distinct().size == next.size) {
            "Model provider IDs must be unique."
        }
        providers = next.toList()
    }

    /**
     * Returns every provider permitted to process this request, in preference order.
     * Local is registered first by the runtime and remains the primary provider.
     * Fallback never widens the request's data-sensitivity permissions.
     */
    fun candidates(request: ModelRequest): List<ModelProvider> {
        val snapshot = providers
        return snapshot.filter { provider ->
            provider.isReady &&
                (request.image == null || provider.supportsImages) &&
                when (request.providerMode) {
                    ProviderMode.LOCAL_ONLY -> provider.isLocal
                    ProviderMode.CLOUD_ONLY -> !provider.isLocal
                    // Image requests never cross the device boundary unless the caller explicitly chooses CLOUD_ONLY.
                    ProviderMode.AUTO -> request.image == null || provider.isLocal
                } &&
                when (request.sensitivity) {
                DataSensitivity.PUBLIC -> true
                DataSensitivity.PERSONAL -> provider.isLocal || provider.supportsPersonalData
                DataSensitivity.CONFIDENTIAL -> provider.isLocal
            }
        }
    }

    fun route(request: ModelRequest): ModelRouteResult {
        val snapshot = providers
        val eligible = candidates(request).firstOrNull()
        return eligible?.let { ModelRouteResult.Available(it) }
            ?: ModelRouteResult.Unavailable(
                when {
                    request.providerMode == ProviderMode.CLOUD_ONLY &&
                        request.sensitivity == DataSensitivity.CONFIDENTIAL ->
                        "Confidential data cannot be sent to Gemini or any other cloud provider. Choose the local-only Qwen route."
                    request.providerMode == ProviderMode.CLOUD_ONLY &&
                        snapshot.none { !it.isLocal && it.isReady } ->
                        "optional cloud provider is not configured or ready. Add an optional Gemini API key in Security."
                    request.providerMode == ProviderMode.CLOUD_ONLY &&
                        request.sensitivity == DataSensitivity.PERSONAL &&
                        snapshot.any { !it.isLocal && it.isReady } ->
                        "Personal-data transfer to Gemini is disabled. Enable the explicit privacy opt-in in Security."
                    request.image != null && request.providerMode != ProviderMode.CLOUD_ONLY &&
                        snapshot.none { it.isReady && it.isLocal && it.supportsImages } ->
                        "Local Qwen vision is not ready. Install the combined Qwen Master Brain + Vision bundle in Security."
                    request.providerMode == ProviderMode.LOCAL_ONLY &&
                        snapshot.none { it.isReady && it.isLocal } ->
                        "Local Qwen is not loaded. Install and load Qwen3.5-2B in Security."
                    request.sensitivity == DataSensitivity.CONFIDENTIAL ->
                        "Confidential requests are device-only. Load Qwen3.5-2B to process this message locally."
                    snapshot.none { it.isReady } ->
                        "No AI model is ready. Download and load Qwen3.5-2B or configure optional Gemini cloud support."
                    else ->
                        "No configured AI provider is permitted to process this request's data sensitivity."
                }
            )
    }

    fun configuredProviderIds(): List<String> = providers.map { it.id }

    fun hasReadyProvider(): Boolean = providers.any { it.isReady }

    fun hasReadyLocalProvider(): Boolean = providers.any { it.isLocal && it.isReady }

    fun hasReadyOnlineProvider(): Boolean = providers.any { !it.isLocal && it.isReady }
}
