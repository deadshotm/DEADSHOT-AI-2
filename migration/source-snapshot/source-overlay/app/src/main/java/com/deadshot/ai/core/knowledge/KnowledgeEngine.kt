package com.deadshot.ai.core.knowledge

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Local, network-free capability catalogue. It deliberately distinguishes planned
 * modules from verified factual knowledge; a catalogue entry is not proof a skill exists.
 */
class KnowledgeEngine(context: Context) {
    private val assets = context.applicationContext.assets
    @Volatile private var loaded: KnowledgeCatalogSnapshot? = null

    @Synchronized
    fun initialize(): KnowledgeCatalogSnapshot {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        return try {
            val manifest = JSONObject(readAsset("knowledge/knowledge_manifest.json"))
            val catalog = JSONObject(readAsset("knowledge/core_knowledge_catalog.json"))
            val runtime = JSONObject(readAsset("knowledge/knowledge_runtime_config.json"))
            val schema = JSONObject(readAsset("knowledge/knowledge_document_schema.json"))

            val categories = parseCategories(manifest.optJSONArray("categories") ?: JSONArray())
            val modules = parseModules(catalog.optJSONArray("modules") ?: JSONArray())
            val categoryIds = categories.map { it.id }.toSet()
            if (categories.isEmpty()) errors += "Knowledge manifest contains no categories."
            val duplicateCategories = categories.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (duplicateCategories.isNotEmpty()) errors += "Duplicate category IDs: ${duplicateCategories.joinToString()}."
            val duplicateModules = modules.groupBy { it.id }.filterValues { it.size > 1 }.keys
            if (duplicateModules.isNotEmpty()) errors += "Duplicate module IDs: ${duplicateModules.joinToString()}."
            val unknownCategories = modules.filter { it.categoryId !in categoryIds }
            if (unknownCategories.isNotEmpty()) errors += "Modules reference unknown categories."
            val planned = modules.count { it.status.equals("planned", true) }
            if (planned > 0) warnings += "$planned catalogue modules are planned, not active."

            val runtimeConfig = runtime.optJSONObject("runtime") ?: JSONObject()
            val snapshot = KnowledgeCatalogSnapshot(
                ready = errors.isEmpty(),
                categories = categories,
                modules = modules,
                maxResults = runtimeConfig.optInt("max_search_results", 10).coerceIn(1, 50),
                maxContextItems = runtimeConfig.optInt("max_context_items", 5).coerceIn(1, 10),
                keywordSearchEnabled = runtimeConfig.optBoolean("enable_keyword_search", true),
                documentSchemaId = schema.optString("schema_id", "unknown"),
                verifiedDocumentCount = 0,
                errors = errors,
                warnings = warnings
            )
            loaded = snapshot
            snapshot
        } catch (error: Exception) {
            val snapshot = KnowledgeCatalogSnapshot(
                ready = false,
                errors = listOf("Knowledge catalogue could not load: ${error.message ?: error.javaClass.simpleName}")
            )
            loaded = snapshot
            snapshot
        }
    }

    fun snapshot(): KnowledgeCatalogSnapshot =
        loaded ?: KnowledgeCatalogSnapshot(ready = false, errors = listOf("Knowledge catalogue has not initialized."))

    fun search(query: String, limit: Int? = null): List<KnowledgeModule> {
        val snapshot = loaded?.takeIf { it.ready && it.keywordSearchEnabled } ?: return emptyList()
        return rankKnowledgeModules(snapshot.modules, query, (limit ?: snapshot.maxResults).coerceAtMost(snapshot.maxResults))
    }

    private fun readAsset(path: String): String =
        assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun parseCategories(array: JSONArray): List<KnowledgeCategory> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val name = item.optString("name").trim()
            if (id.isNotEmpty() && name.isNotEmpty()) add(KnowledgeCategory(id, name))
        }
    }

    private fun parseModules(array: JSONArray): List<KnowledgeModule> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val category = item.optString("category_id").trim()
            val title = item.optString("title").trim()
            if (id.isEmpty() || category.isEmpty() || title.isEmpty()) continue
            val topicsArray = item.optJSONArray("topics") ?: JSONArray()
            val topics = buildList {
                for (j in 0 until topicsArray.length()) {
                    topicsArray.optString(j).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
            add(KnowledgeModule(id, category, title, topics, item.optString("status", "unknown")))
        }
    }
}

data class KnowledgeCategory(val id: String, val name: String)

data class KnowledgeModule(
    val id: String,
    val categoryId: String,
    val title: String,
    val topics: List<String>,
    val status: String
)

data class KnowledgeCatalogSnapshot(
    val ready: Boolean,
    val categories: List<KnowledgeCategory> = emptyList(),
    val modules: List<KnowledgeModule> = emptyList(),
    val maxResults: Int = 10,
    val maxContextItems: Int = 5,
    val keywordSearchEnabled: Boolean = true,
    val documentSchemaId: String = "unknown",
    val verifiedDocumentCount: Int = 0,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList()
)

/** Pure ranking function, shared by the local provider and JVM tests. */
internal fun rankKnowledgeModules(
    modules: List<KnowledgeModule>,
    query: String,
    limit: Int
): List<KnowledgeModule> {
    if (limit <= 0) return emptyList()
    val terms = knowledgeTokens(query)
    if (terms.isEmpty()) return emptyList()
    return modules.mapNotNull { module ->
        val title = knowledgeTokens(module.title + " " + module.id)
        val topics = knowledgeTokens(module.topics.joinToString(" "))
        val score = terms.sumOf { term ->
            (if (term in title) 3 else 0) + (if (term in topics) 1 else 0)
        }
        if (score == 0) null else module to score
    }.sortedWith(
        compareByDescending<Pair<KnowledgeModule, Int>> { it.second }
            .thenBy { if (it.first.status.equals("verified", true)) 0 else 1 }
            .thenBy { it.first.title }
    ).take(limit).map { it.first }
}

private fun knowledgeTokens(value: String): Set<String> =
    Regex("[\\p{L}\\p{N}]+").findAll(value.lowercase(Locale.ROOT))
        .map { it.value }.filter { it.length >= 2 }.toSet()

/** Supplies a small, local-only catalogue context to model providers. */
class LocalKnowledgeContextProvider(context: Context) {
    private val engine = KnowledgeEngine(context.applicationContext)
    private val loadMutex = Mutex()
    @Volatile private var initialized = false

    suspend fun contextFor(query: String): String = withContext(Dispatchers.IO) {
        if (!initialized) {
            loadMutex.withLock {
                if (!initialized) {
                    engine.initialize()
                    initialized = true
                }
            }
        }
        val snapshot = engine.snapshot()
        if (!snapshot.ready || query.isBlank()) return@withContext ""
        val matches = engine.search(query, snapshot.maxContextItems)
        if (matches.isEmpty()) return@withContext ""
        buildString {
            appendLine("LOCAL DEADSHOT CAPABILITY CATALOGUE (metadata only; not factual evidence):")
            appendLine("No verified knowledge documents are bundled yet. A 'planned' status means not implemented; never claim it is active.")
            matches.forEach { module ->
                append("- [${module.status}] ${module.title}: ")
                appendLine(module.topics.take(6).joinToString(", "))
            }
            appendLine("Use this catalogue only to answer questions about the project's declared modules. Do not treat it as domain knowledge.")
        }.take(1_000)
    }

    suspend fun health(): KnowledgeCatalogSnapshot = withContext(Dispatchers.IO) {
        if (!initialized) {
            loadMutex.withLock {
                if (!initialized) {
                    engine.initialize()
                    initialized = true
                }
            }
        }
        engine.snapshot()
    }
}
