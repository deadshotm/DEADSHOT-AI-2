package com.deadshot.ai.core.providers

import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelProvider
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ModelResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

internal const val GEMINI_INTERACTIONS_ENDPOINT =
    "https://generativelanguage.googleapis.com/v1beta/interactions"

/**
 * Optional online provider using Google's stateless Interactions REST API.
 * The API key is obtained from the encrypted store at request time and is never
 * written to logs. store=false opts out of server-side interaction retention.
 */
class GeminiInteractionsProvider(
    private val apiKey: () -> String?,
    private val allowPersonalData: () -> Boolean,
    private val modelId: () -> String
) : ModelProvider {
    override val id: String = "google-gemini-interactions"
    override val supportsPersonalData: Boolean
        get() = allowPersonalData()

    override val isReady: Boolean
        get() = runCatching { !apiKey().isNullOrBlank() }.getOrDefault(false)


    override suspend fun generateStreaming(
        request: ModelRequest,
        onChunk: suspend (String) -> Unit
    ): Result<ModelResponse> = withContext(Dispatchers.IO) {
        val result = runCatching {
            require(request.sensitivity != DataSensitivity.CONFIDENTIAL) {
                "Confidential data is never sent to an online provider."
            }
            require(request.sensitivity != DataSensitivity.PERSONAL || allowPersonalData()) {
                "Personal-data transfer is disabled. Mark only non-personal prompts as public or enable the privacy setting."
            }
            val secret = apiKey()?.trim().orEmpty()
            require(secret.isNotEmpty()) { "Gemini API key is not configured." }
            val model = modelId().trim()
            require(MODEL_ID.matches(model)) { "Gemini model ID is invalid." }
            require(request.prompt.isNotBlank()) { "Prompt cannot be blank." }
            require(request.prompt.length <= MAX_PROMPT_CHARS) { "Prompt is too long for this mobile client." }

            val connection = (URL(GEMINI_INTERACTIONS_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("x-goog-api-key", secret)
            }
            try {
                // Disconnect the underlying HTTP stream immediately when Stop/cancellation
                // cancels this request, rather than waiting for the 90-second read timeout.
                currentCoroutineContext().job.invokeOnCompletion { connection.disconnect() }
                val payload = JSONObject()
                    .put("model", model)
                    .put("input", request.prompt)
                    .put("store", false)
                    .put("stream", true)
                connection.outputStream.use { stream ->
                    stream.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                    stream.flush()
                }
                val status = connection.responseCode
                if (status !in 200..299) {
                    val body = connection.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val message = runCatching {
                        JSONObject(body).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                    throw IllegalStateException(
                        if (message.isNotBlank()) "Gemini API error (HTTP $status): ${message.take(500)}"
                        else "Gemini streaming request failed with HTTP $status. Check model access, API key, free-tier quota and network."
                    )
                }

                val output = StringBuilder()
                var interactionCompleted = false
                var interactionFailed = false
                connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
                    var data = StringBuilder()
                    var sseEventName = ""
                    suspend fun consumeEvent() {
                        if (data.isEmpty()) return
                        val event = JSONObject(data.toString())
                        val eventType = event.optString("event_type").ifBlank {
                            event.optString("type").ifBlank { sseEventName }
                        }
                        when (eventType) {
                            "step.delta" -> {
                                val delta = event.optJSONObject("delta")
                                if (delta?.optString("type") == "text") {
                                    val chunk = delta.optString("text")
                                    if (chunk.isNotEmpty()) {
                                        output.append(chunk)
                                        onChunk(chunk)
                                    }
                                }
                            }
                            "interaction.completed" -> interactionCompleted = true
                            "interaction.failed", "error" -> {
                                interactionFailed = true
                                val detail = event.optJSONObject("error")?.optString("message").orEmpty()
                                throw IllegalStateException(detail.ifBlank { "Gemini interaction failed during streaming." })
                            }
                        }
                        data = StringBuilder()
                        sseEventName = ""
                    }
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        when {
                            line.isBlank() -> consumeEvent()
                            line.startsWith("event:") -> sseEventName = line.substringAfter("event:").trim()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substringAfter("data:").trimStart())
                            }
                            line.startsWith(":") -> Unit
                        }
                    }
                    consumeEvent()
                }
                val answer = output.toString().trim()
                require(!interactionFailed) { "Gemini interaction failed." }
                require(interactionCompleted) { "Gemini stream ended before interaction.completed. The response is incomplete; retry the request." }
                require(answer.isNotBlank()) { "Gemini streaming completed without any text deltas. Check model support and API response events." }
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

    override suspend fun generate(request: ModelRequest): Result<ModelResponse> = withContext(Dispatchers.IO) {
        val result = runCatching {
            require(request.sensitivity != DataSensitivity.CONFIDENTIAL) {
                "Confidential data is never sent to an online provider."
            }
            require(request.sensitivity != DataSensitivity.PERSONAL || allowPersonalData()) {
                "Personal-data transfer is disabled. Mark only non-personal prompts as public or enable the privacy setting."
            }
            val secret = apiKey()?.trim().orEmpty()
            require(secret.isNotEmpty()) { "Gemini API key is not configured." }
            val model = modelId().trim()
            require(MODEL_ID.matches(model)) { "Gemini model ID is invalid." }
            require(request.prompt.isNotBlank()) { "Prompt cannot be blank." }
            require(request.prompt.length <= MAX_PROMPT_CHARS) { "Prompt is too long for this mobile client." }

            val connection = (URL(GEMINI_INTERACTIONS_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-goog-api-key", secret)
            }

            try {
                val payload = JSONObject()
                    .put("model", model)
                    .put("input", request.prompt)
                    .put("store", false)
                connection.outputStream.use { stream ->
                    stream.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                    stream.flush()
                }

                val status = connection.responseCode
                val responseText = if (status in 200..299) {
                    connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else {
                    val body = connection.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val message = runCatching {
                        JSONObject(body).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                    throw IllegalStateException(
                        if (message.isNotBlank()) "Gemini API error (HTTP $status): ${message.take(500)}"
                        else "Gemini API request failed with HTTP $status. Check model access, free-tier quota and network."
                    )
                }

                val answer = extractGeminiOutputText(JSONObject(responseText))
                require(answer.isNotBlank()) { "Gemini returned no text output." }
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
        val MODEL_ID = Regex("^[A-Za-z0-9][A-Za-z0-9.-]{1,79}$")
    }
}

/**
 * Handles the actual REST response shape: output_text convenience field or
 * a steps timeline containing model_output/content/text blocks.
 */
internal fun extractGeminiOutputText(root: JSONObject): String {
    root.optString("output_text").trim().takeIf { it.isNotEmpty() }?.let { return it }
    val output = root.opt("steps") ?: root.opt("output") ?: root.opt("outputs")
    val chunks = mutableListOf<String>()
    collectGeminiOutputText(output, chunks)
    return chunks.joinToString("\n").trim()
}

private fun collectGeminiOutputText(value: Any?, target: MutableList<String>) {
    when (value) {
        is JSONArray -> for (index in 0 until value.length()) collectGeminiOutputText(value.opt(index), target)
        is JSONObject -> {
            val type = value.optString("type")
            if (type == "model_output" || type == "text" || type.isBlank()) {
                val direct = value.optString("text").trim()
                if (direct.isNotEmpty()) target += direct
                else {
                    collectGeminiOutputText(value.opt("content"), target)
                    collectGeminiOutputText(value.opt("parts"), target)
                }
            }
        }
    }
}
