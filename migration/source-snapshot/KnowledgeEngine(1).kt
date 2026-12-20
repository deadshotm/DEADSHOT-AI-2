package com.deadshot.ai.core.knowledge

import android.content.Context

/**
 * Application-facing entry point for DEADSHOT's bundled Knowledge Base.
 *
 * This class coordinates loading and querying. A CentralBrain or TaskOrchestrator
 * can depend on this API without reading JSON assets directly.
 *
 * IMPORTANT:
 * - Call initialize()/reload() off the main thread because asset I/O and JSON
 *   parsing are synchronous.
 * - This is a local catalog/search foundation, not an LLM or semantic retrieval engine.
 * - Only modules/content actually present and verified should be treated as knowledge.
 */
class KnowledgeEngine(context: Context) {

    private val repository = KnowledgeRepository(context.applicationContext)

    @Volatile
    private var currentResult: KnowledgeLoadResult? = null

    @Volatile
    private var currentState: KnowledgeEngineState = KnowledgeEngineState.NOT_INITIALIZED

    /**
     * Loads and validates the four bundled knowledge JSON files.
     * Repeated calls replace the in-memory snapshot.
     */
    @Synchronized
    fun initialize(): KnowledgeEngineSnapshot {
        currentState = KnowledgeEngineState.LOADING
        val result = repository.load()
        currentResult = result
        currentState = if (result.success) {
            KnowledgeEngineState.READY
        } else {
            KnowledgeEngineState.ERROR
        }
        return snapshot()
    }

    /** Reloads the assets and replaces the current in-memory snapshot. */
    @Synchronized
    fun reload(): KnowledgeEngineSnapshot = initialize()

    /** Returns the current state without triggering disk or asset I/O. */
    fun state(): KnowledgeEngineState = currentState

    /** Returns a safe summary of the last load attempt. */
    fun snapshot(): KnowledgeEngineSnapshot {
        val result = currentResult
        return KnowledgeEngineSnapshot(
            state = currentState,
            categoryCount = result?.categories?.size ?: 0,
            moduleCount = result?.modules?.size ?: 0,
            errors = result?.errors.orEmpty(),
            warnings = result?.warnings.orEmpty(),
            settings = result?.settings ?: KnowledgeRuntimeSettings()
        )
    }

    /**
     * Searches the loaded catalog using keyword matching.
     * Returns an empty list if initialization has not succeeded.
     */
    fun search(
        query: String,
        categoryId: String? = null,
        limit: Int? = null
    ): List<KnowledgeModule> {
        val result = currentResult ?: return emptyList()
        if (!result.success || !result.settings.keywordSearchEnabled) return emptyList()
        return repository.search(
            loaded = result,
            query = query,
            categoryId = categoryId,
            limit = limit
        )
    }

    /** Lists all categories from the validated manifest. */
    fun categories(): List<KnowledgeCategory> =
        currentResult?.takeIf { it.success }?.categories.orEmpty()

    /** Lists catalog modules, including planned entries with their honest status. */
    fun modules(categoryId: String? = null): List<KnowledgeModule> =
        currentResult?.takeIf { it.success }
            ?.modules
            ?.filter { categoryId.isNullOrBlank() || it.categoryId == categoryId }
            .orEmpty()
}

enum class KnowledgeEngineState {
    NOT_INITIALIZED,
    LOADING,
    READY,
    ERROR
}

data class KnowledgeEngineSnapshot(
    val state: KnowledgeEngineState,
    val categoryCount: Int,
    val moduleCount: Int,
    val errors: List<String>,
    val warnings: List<String>,
    val settings: KnowledgeRuntimeSettings
)
