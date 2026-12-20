package com.deadshot.ai.core.providers

import android.content.Context
import android.util.Base64
import com.deadshot.ai.core.workflow.AndroidKeystoreCreatorProjectDataProtector
import java.nio.charset.StandardCharsets

/**
 * Qwen Model Studio settings. API secrets are AES-GCM encrypted with an Android
 * Keystore key; workspace/model preferences contain no credential material.
 */
class QwenCloudConfigurationStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "deadshot_qwen_cloud", Context.MODE_PRIVATE
    )
    private val protector = AndroidKeystoreCreatorProjectDataProtector(
        alias = "deadshot.qwen.cloud.api.aes.v1"
    )

    fun saveApiKey(value: String) {
        val secret = value.trim()
        require(secret.length in 8..4096) { "Enter a valid Qwen Model Studio API key." }
        val encrypted = protector.encrypt(secret.toByteArray(StandardCharsets.UTF_8))
        val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(preferences.edit().putString(KEY_API_KEY, encoded).commit()) {
            "Could not save the encrypted Qwen API key."
        }
    }

    fun readApiKey(): String? {
        val encoded = preferences.getString(KEY_API_KEY, null) ?: return null
        return runCatching {
            val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
            String(protector.decrypt(encrypted), StandardCharsets.UTF_8).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun hasApiKey(): Boolean = !readApiKey().isNullOrBlank()

    fun clearApiKey() {
        check(
            preferences.edit()
                .remove(KEY_API_KEY)
                .putBoolean(KEY_ALLOW_PERSONAL, false)
                .commit()
        ) {
            "Could not remove the saved Qwen API key."
        }
    }

    fun setAllowPersonalData(allow: Boolean) {
        check(preferences.edit().putBoolean(KEY_ALLOW_PERSONAL, allow).commit()) {
            "Could not save the Qwen Cloud privacy setting."
        }
    }

    fun workspaceId(): String = preferences.getString(KEY_WORKSPACE, "").orEmpty()
    fun region(): String = preferences.getString(KEY_REGION, DEFAULT_REGION) ?: DEFAULT_REGION
    fun modelId(): String = preferences.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
    fun allowPersonalData(): Boolean = preferences.getBoolean(KEY_ALLOW_PERSONAL, false)

    fun saveSettings(workspaceId: String, region: String, modelId: String, allowPersonalData: Boolean) {
        val workspace = workspaceId.trim()
        val selectedRegion = region.trim().lowercase()
        val selectedModel = modelId.trim().lowercase()
        require(WORKSPACE_ID.matches(workspace)) { "Workspace ID contains unsupported characters." }
        require(selectedRegion in SUPPORTED_REGIONS) { "Select a supported Qwen Cloud region." }
        require(selectedModel in SUPPORTED_MODELS) { "Choose a documented Qwen3.5 vision-capable cloud model." }
        val saved = preferences.edit()
            .putString(KEY_WORKSPACE, workspace)
            .putString(KEY_REGION, selectedRegion)
            .putString(KEY_MODEL, selectedModel)
            .putBoolean(KEY_ALLOW_PERSONAL, allowPersonalData)
            .commit()
        check(saved) { "Could not save Qwen Cloud settings." }
    }

    fun isConfigured(): Boolean =
        hasApiKey() &&
            WORKSPACE_ID.matches(workspaceId()) &&
            region() in SUPPORTED_REGIONS &&
            modelId() in SUPPORTED_MODELS

    companion object {
        const val DEFAULT_REGION = "ap-southeast-1"
        const val DEFAULT_MODEL = "qwen3.5-flash"
        val SUPPORTED_REGIONS = setOf("ap-southeast-1", "us-east-1", "eu-central-1")
        private const val KEY_API_KEY = "encrypted_api_key"
        private const val KEY_WORKSPACE = "workspace_id"
        private const val KEY_REGION = "region"
        private const val KEY_MODEL = "model_id"
        private const val KEY_ALLOW_PERSONAL = "allow_personal_data"
        private val WORKSPACE_ID = Regex("^[A-Za-z0-9-]{1,63}$")
        val SUPPORTED_MODELS = setOf(
            "qwen3.5-flash",
            "qwen3.5-plus",
            "qwen3.5-397b-a17b",
            "qwen3.5-122b-a10b",
            "qwen3.5-27b",
            "qwen3.5-35b-a3b"
        )
    }
}
