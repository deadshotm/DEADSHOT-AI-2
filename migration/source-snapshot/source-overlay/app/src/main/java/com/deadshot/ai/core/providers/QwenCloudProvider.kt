package com.deadshot.ai.core.providers

import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelProvider
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Online Qwen-family provider using Alibaba Cloud Model Studio's OpenAI-compatible
 * multimodal Chat Completions API. It is optional and never used for image requests
 * unless the caller explicitly selects CLOUD_ONLY.
 */
class QwenCloudProvider(
    private val apiKey: () -> String?,
    private val workspaceId: () -> String,
    private val region: () -> String,
    private val allowPersonalData: () -> Boolean,
    private val modelId: () -> String
) : ModelProvider {
    override val id: String = "qwen-cloud-model-studio"
    override val supportsPersonalData: Boolean
        get() = allowPersonalData()
    override val supportsImages: Boolean = true
    override val isReady: Boolean
        get() = runCatching {
            !apiKey().isNullOrBlank() &&
                WORKSPACE_ID.matches(workspaceId().trim()) &&
                region().trim() in SUPPORTED_REGIONS &&
                modelId().trim().lowercase() in SUPPORTED_MODELS
        }.getOrDefault(false)

    override suspend fun generate(request: ModelRequest): Result<ModelResponse> =
        withContext(Dispatchers.IO) {
            val result = runCatching {
                require(request.sensitivity != DataSensitivity.CONFIDENTIAL) {
                    "Confidential data is never sent to Qwen Cloud."
                }
                require(request.sensitivity != DataSensitivity.PERSONAL || allowPersonalData()) {
                    "Personal-data transfer to Qwen Cloud is disabled. Enable it explicitly in Qwen Cloud settings."
                }
                require(request.prompt.isNotBlank()) { "Prompt cannot be blank." }
                require(request.prompt.length <= MAX_PROMPT_CHARS) { "Prompt exceeds the mobile API request limit." }

                val secret = apiKey()?.trim().orEmpty()
                require(secret.isNotEmpty()) { "Qwen Cloud API key is not configured." }
                val workspace = workspaceId().trim()
                require(WORKSPACE_ID.matches(workspace)) { "Qwen Cloud workspace ID is invalid." }
                val selectedRegion = region().trim()
                require(selectedRegion in SUPPORTED_REGIONS) { "Unsupported Qwen Cloud region." }
                val selectedModel = modelId().trim().lowercase()
                require(selectedModel in SUPPORTED_MODELS) { "Choose a documented Qwen3.5 vision-capable cloud model." }

                val endpoint = URL(
                    "https://$workspace.$selectedRegion.maas.aliyuncs.com/compatible-mode/v1/chat/completions"
                )
                val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    useCaches = false
                    setRequestProperty("Authorization", "Bearer $secret")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }

                try {
                    val payload = JSONObject()
                        .put("model", selectedModel)
                        .put("messages", JSONArray().put(buildQwenUserMessage(request)))
                        .put("stream", false)
                    connection.outputStream.use { stream ->
                        stream.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                        stream.flush()
                    }

                    val status = connection.responseCode
                    val body = if (status in 200..299) {
                        connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    } else {
                        val errorBody = connection.errorStream
                            ?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                        val message = runCatching {
                            JSONObject(errorBody).optJSONObject("error")?.optString("message")
                        }.getOrNull().orEmpty()
                        throw IllegalStateException(
                            if (message.isNotBlank()) "Qwen Model Studio error (HTTP $status): ${message.take(500)}"
                            else "Qwen Model Studio request failed (HTTP $status). Check region, workspace, model access, quota and billing."
                        )
                    }

                    val answer = extractQwenChatCompletionText(JSONObject(body))
                    require(answer.isNotBlank()) { "Qwen Cloud returned no text output." }
                    ModelResponse(answer, id)
                } finally {
                    connection.disconnect()
                }
            }
            result.exceptionOrNull()?.let { error ->
                if (error is CancellationException) throw error
            }
            result
        }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 90_000
        const val MAX_PROMPT_CHARS = 60_000
        val SUPPORTED_REGIONS = QwenCloudConfigurationStore.SUPPORTED_REGIONS
        val WORKSPACE_ID = Regex("^[A-Za-z0-9-]{1,63}$")
        val SUPPORTED_MODELS = QwenCloudConfigurationStore.SUPPORTED_MODELS
    }
}

internal fun buildQwenUserMessage(request: ModelRequest): JSONObject {
    val image = request.image ?: return JSONObject()
        .put("role", "user")
        .put("content", request.prompt)
    require(image.mimeType == "image/jpeg") { "Qwen Cloud currently accepts the captured JPEG image format only." }
    require(image.bytes.isNotEmpty() && image.bytes.size <= 2 * 1024 * 1024) {
        "Image payload exceeds the 2 MiB mobile safety limit."
    }
    val base64 = Base64.getEncoder().encodeToString(image.bytes)
    val content = JSONArray()
        .put(
            JSONObject()
                .put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64"))
        )
        .put(JSONObject().put("type", "text").put("text", request.prompt))
    return JSONObject().put("role", "user").put("content", content)
}

internal fun extractQwenChatCompletionText(root: JSONObject): String {
    val choices = root.optJSONArray("choices")
        ?: throw IllegalStateException("Qwen Cloud response did not contain a choices array.")
    val message = choices.optJSONObject(0)?.optJSONObject("message")
        ?: throw IllegalStateException("Qwen Cloud response did not contain a message.")
    val content = message.opt("content")
    return when (content) {
        is String -> content.trim()
        is JSONArray -> buildString {
            for (index in 0 until content.length()) {
                val part = content.optJSONObject(index) ?: continue
                val text = part.optString("text").trim()
                if (text.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(text)
                }
            }
        }.trim()
        else -> ""
    }
}
