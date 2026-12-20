package com.deadshot.ai.core.memory

import java.util.Locale

/**
 * Bounded keyword retrieval over the existing encrypted local store.
 * This is deliberately not described as vector or semantic memory.
 */
fun EncryptedMemoryStore.searchRelevant(
    query: String,
    limit: Int = 5,
    maxCharacters: Int = 6_000
): List<MemoryEntry> {
    if (limit <= 0 || query.isBlank()) return emptyList()
    val queryTerms = tokenizeMemoryText(query)
    if (queryTerms.isEmpty()) return emptyList()

    val matches = list()
        .mapNotNull { entry ->
            val entryTerms = tokenizeMemoryText(entry.text + " " + entry.category)
            val overlap = queryTerms.count { it in entryTerms }
            if (overlap == 0) null else entry to overlap
        }
        .sortedWith(
            compareByDescending<Pair<MemoryEntry, Int>> { it.second }
                .thenByDescending { it.first.createdAtEpochMs }
        )
        .take(limit)

    val selected = mutableListOf<MemoryEntry>()
    var usedCharacters = 0
    for ((entry, _) in matches) {
        val remaining = maxCharacters - usedCharacters
        if (remaining <= 0) break
        val clipped = if (entry.text.length > remaining) entry.copy(text = entry.text.take(remaining)) else entry
        selected.add(clipped)
        usedCharacters += clipped.text.length
    }
    return selected
}

/**
 * Keeps local memory bounded for phone storage. Oldest entries are evicted
 * before a new entry is committed; the encrypted store itself remains the source
 * of truth.
 */
fun EncryptedMemoryStore.saveBounded(
    text: String,
    category: String = "general",
    maxEntries: Int = 200,
    maxEntryCharacters: Int = 6_000
): MemoryEntry {
    require(maxEntries in 1..2_000) { "Memory entry cap is outside the supported range." }
    require(text.isNotBlank()) { "Memory text cannot be blank." }
    val boundedText = text.trim().take(maxEntryCharacters.coerceIn(100, 10_000))
    val existing = list().sortedBy { it.createdAtEpochMs }
    val excess = (existing.size - maxEntries + 1).coerceAtLeast(0)
    existing.take(excess).forEach { delete(it.id) }
    return save(boundedText, category)
}

private fun tokenizeMemoryText(value: String): Set<String> {
    return value.lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .asSequence()
        .map(String::trim)
        .filter { it.length >= 2 }
        .toSet()
}
