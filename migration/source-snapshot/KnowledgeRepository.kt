package com.deadshot.ai.core.knowledge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * Loads the bundled DEADSHOT knowledge configuration from app/src/main/assets/knowledge.
 *
 * This class performs local JSON parsing only. It does not execute imported content,
 * access the network, train a model, or claim that planned knowledge modules are active.
 *
 * Call load() and search() from a background thread when used from the UI.
 */
class KnowledgeRepository(context: Context) {

    private val appContext = context.applicationContext
    private val assetDirectory = "knowledge"

    fun load(): KnowledgeLoadResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val manifestJson = readJson("knowledge_manifest.json", errors) ?: return failed(errors, warnings)
        val catalogJson = readJson("core_knowledge_catalog.json", errors) ?: return failed(errors, warnings)
        val runtimeJson = readJson("knowledge_runtime_config.json", errors) ?: return failed(errors, warnings)
        val schemaJson = readJson("knowledge_document_schema.json", errors) ?: return failed(errors, warnings)

        return try {
            val categories = parseCategories(manifestJson)
            val modules = parseModules(catalogJson)
            val settings = parseRuntimeSettings(runtimeJson)
            val documentSchema = parseDocumentSchema(schemaJson)

            if (categories.isEmpty()) {
                errors += "Knowledge manifest contains no categories."
            }

            val categoryIds = categories.map { it.id }.toSet()
            val duplicateCategoryIds = categories.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (duplicateCategoryIds.isNotEmpty()) {
                errors += "Duplicate category IDs: ${duplicateCategoryIds.joinToString()}."
            }

            val duplicateModuleIds = modules.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (duplicateModuleIds.isNotEmpty()) {
                errors += "Duplicate module IDs: ${duplicateModuleIds.joinToString()}."
            }

            val unknownCategoryModules = modules.filter { it.categoryId !in categoryIds }
            if (unknownCategoryModules.isNotEmpty()) {
                errors += "Modules reference unknown categories: " +
                    unknownCategoryModules.joinToString { "${it.id} -> ${it.categoryId}" } + "."
            }

            val plannedCount = modules.count { it.status.equals("planned", ignoreCase = true) }
            if (plannedCount > 0) {
                warnings += "$plannedCount knowledge modules are marked planned; they are catalog entries, not active knowledge content."
            }

            if (errors.isNotEmpty()) {
                KnowledgeLoadResult(
                    success = false,
                    categories = categories,
                    modules = modules,
                    settings = settings,
                    documentSchema = documentSchema,
                    errors = errors,
                    warnings = warnings
                )
            } else {
                KnowledgeLoadResult(
                    success = true,
                    categories = categories,
                    modules = modules,
                    settings = settings,
                    documentSchema = documentSchema,
                    errors = emptyList(),
                    warnings = warnings
                )
            }
        } catch (exception: Exception) {
            errors += "Knowledge JSON parsing failed: ${exception.message ?: exception.javaClass.simpleName}"
            failed(errors, warnings)
        }
    }

    /**
     * Basic keyword search over module titles, IDs and topics.
     * Semantic search is intentionally not claimed or implemented here.
     */
    fun search(
        loaded: KnowledgeLoadResult,
        query: String,
        categoryId: String? = null,
        limit: Int? = null
    ): List<KnowledgeModule> {
        if (!loaded.success) return emptyList()

        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val maxResults = (limit ?: loaded.settings.maxSearchResults).coerceAtLeast(0)
        if (maxResults == 0) return emptyList()

        return loaded.modules.asSequence()
            .filter { categoryId.isNullOrBlank() || it.categoryId == categoryId }
            .filter { module ->
                normalizedQuery.isBlank() ||
                    module.id.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    module.title.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                    module.topics.any { it.lowercase(Locale.ROOT).contains(normalizedQuery) }
            }
            .take(maxResults)
            .toList()
    }

    private fun readJson(fileName: String, errors: MutableList<String>): JSONObject? {
        return try {
            val path = "$assetDirectory/$fileName"
            val text = appContext.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(text)
        } catch (exception: IOException) {
            errors += "Missing or unreadable asset '$assetDirectory/$fileName'."
            null
        } catch (exception: Exception) {
            errors += "Invalid JSON in '$assetDirectory/$fileName': ${exception.message ?: "parse error"}."
            null
        }
    }

    private fun parseCategories(root: JSONObject): List<KnowledgeCategory> {
        val array = root.optJSONArray("categories") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val name = item.optString("name").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    add(KnowledgeCategory(id = id, name = name))
                }
            }
        }
    }

    private fun parseModules(root: JSONObject): List<KnowledgeModule> {
        val array = root.optJSONArray("modules") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val categoryId = item.optString("category_id").trim()
                val title = item.optString("title").trim()
                if (id.isEmpty() || categoryId.isEmpty() || title.isEmpty()) continue

                val topicArray = item.optJSONArray("topics") ?: JSONArray()
                val topics = buildList {
                    for (topicIndex in 0 until topicArray.length()) {
                        val topic = topicArray.optString(topicIndex).trim()
                        if (topic.isNotEmpty()) add(topic)
                    }
                }

                add(
                    KnowledgeModule(
                        id = id,
                        categoryId = categoryId,
                        title = title,
                        topics = topics,
                        status = item.optString("status", "unknown")
                    )
                )
            }
        }
    }

    private fun parseRuntimeSettings(root: JSONObject): KnowledgeRuntimeSettings {
        val runtime = root.optJSONObject("runtime") ?: JSONObject()
        val sourcePolicy = root.optJSONObject("source_policy") ?: JSONObject()
        val learningPolicy = root.optJSONObject("learning_policy") ?: JSONObject()
        val resourceLimits = root.optJSONObject("resource_limits") ?: JSONObject()

        val supported = runtime.optJSONArray("supported_languages") ?: JSONArray()
        val languages = buildList {
            for (index in 0 until supported.length()) {
                val value = supported.optString(index).trim()
                if (value.isNotEmpty()) add(value)
            }
        }

        return KnowledgeRuntimeSettings(
            defaultLanguage = runtime.optString("default_language", "auto"),
            supportedLanguages = languages.ifEmpty { listOf("bn", "en") },
            fallbackLanguage = runtime.optString("fallback_language", "en"),
            maxSearchResults = runtime.optInt("max_search_results", 10).coerceIn(1, 100),
            maxContextItems = runtime.optInt("max_context_items", 5).coerceIn(1, 50),
            keywordSearchEnabled = runtime.optBoolean("enable_keyword_search", true),
            semanticSearchEnabled = runtime.optBoolean("enable_semantic_search", false),
            requireSources = sourcePolicy.optBoolean("require_source_for_factual_content", true),
            allowUnverifiedAnswers = sourcePolicy.optBoolean("allow_unverified_content_in_answers", false),
            userFeedbackEnabled = learningPolicy.optBoolean("allow_user_feedback", true),
            reviewBeforeUpdate = learningPolicy.optBoolean("require_review_before_knowledge_update", true),
            automaticModelTraining = learningPolicy.optBoolean("automatic_model_training", false),
            maxDocumentSizeMb = resourceLimits.optInt("max_document_size_mb", 5).coerceIn(1, 100),
            maxDocumentsPerImport = resourceLimits.optInt("max_documents_per_import", 20).coerceIn(1, 500)
        )
    }

    private fun parseDocumentSchema(root: JSONObject): KnowledgeDocumentSchema {
        val required = root.optJSONArray("required_fields") ?: JSONArray()
        val requiredFields = buildList {
            for (index in 0 until required.length()) {
                val value = required.optString(index).trim()
                if (value.isNotEmpty()) add(value)
            }
        }

        return KnowledgeDocumentSchema(
            schemaId = root.optString("schema_id", "unknown"),
            schemaVersion = root.optString("schema_version", "unknown"),
            requiredFields = requiredFields,
            templateAvailable = root.optJSONObject("document_template") != null
        )
    }

    private fun failed(
        errors: List<String>,
        warnings: List<String>
    ) = KnowledgeLoadResult(
        success = false,
        categories = emptyList(),
        modules = emptyList(),
        settings = KnowledgeRuntimeSettings(),
        documentSchema = KnowledgeDocumentSchema(),
        errors = errors,
        warnings = warnings
    )
}

data class KnowledgeCategory(
    val id: String,
    val name: String
)

data class KnowledgeModule(
    val id: String,
    val categoryId: String,
    val title: String,
    val topics: List<String>,
    val status: String
)

data class KnowledgeRuntimeSettings(
    val defaultLanguage: String = "auto",
    val supportedLanguages: List<String> = listOf("bn", "en"),
    val fallbackLanguage: String = "en",
    val maxSearchResults: Int = 10,
    val maxContextItems: Int = 5,
    val keywordSearchEnabled: Boolean = true,
    val semanticSearchEnabled: Boolean = false,
    val requireSources: Boolean = true,
    val allowUnverifiedAnswers: Boolean = false,
    val userFeedbackEnabled: Boolean = true,
    val reviewBeforeUpdate: Boolean = true,
    val automaticModelTraining: Boolean = false,
    val maxDocumentSizeMb: Int = 5,
    val maxDocumentsPerImport: Int = 20
)

data class KnowledgeDocumentSchema(
    val schemaId: String = "unknown",
    val schemaVersion: String = "unknown",
    val requiredFields: List<String> = emptyList(),
    val templateAvailable: Boolean = false
)

data class KnowledgeLoadResult(
    val success: Boolean,
    val categories: List<KnowledgeCategory>,
    val modules: List<KnowledgeModule>,
    val settings: KnowledgeRuntimeSettings,
    val documentSchema: KnowledgeDocumentSchema,
    val errors: List<String>,
    val warnings: List<String>
)
