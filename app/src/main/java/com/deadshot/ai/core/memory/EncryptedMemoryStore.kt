package com.deadshot.ai.core.memory

import android.content.Context
import android.util.Base64
import com.deadshot.ai.core.security.SecureVault
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID

data class MemoryEntry(
    val id: String,
    val text: String,
    val createdAtEpochMs: Long,
    val category: String
)

/**
 * Small, app-private encrypted memory store.
 * Every persisted payload is AES-GCM encrypted with an Android Keystore key.
 * This is a local foundation, not semantic/vector memory.
 */
class EncryptedMemoryStore(
    context: Context,
    private val vault: SecureVault = SecureVault("deadshot.memory.v1")
) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "deadshot_encrypted_memory", Context.MODE_PRIVATE
    )

    @Synchronized
    fun save(text: String, category: String = "general", nowEpochMs: Long = System.currentTimeMillis()): MemoryEntry {
        require(text.isNotBlank()) { "Memory text cannot be blank." }
        val entry = MemoryEntry(UUID.randomUUID().toString(), text.trim(), nowEpochMs, category.trim().ifBlank { "general" })
        val entries = readAll().toMutableList()
        entries.add(entry)
        persist(entries)
        return entry
    }

    @Synchronized
    fun list(): List<MemoryEntry> = readAll().sortedByDescending { it.createdAtEpochMs }

    @Synchronized
    fun find(id: String): MemoryEntry? = readAll().firstOrNull { it.id == id }

    @Synchronized
    fun delete(id: String): Boolean {
        val entries = readAll().toMutableList()
        val removed = entries.removeAll { it.id == id }
        if (removed) persist(entries)
        return removed
    }

    @Synchronized
    fun deleteAll() {
        check(preferences.edit().remove(KEY_PAYLOAD).commit()) {
            "Unable to clear encrypted memory."
        }
    }

    private fun readAll(): List<MemoryEntry> {
        val encoded = preferences.getString(KEY_PAYLOAD, null) ?: return emptyList()
        val sealed = JSONObject(encoded)
        val iv = Base64.decode(sealed.getString("iv"), Base64.NO_WRAP)
        val ciphertext = Base64.decode(sealed.getString("data"), Base64.NO_WRAP)
        val plaintext = vault.decrypt(SecureVault.SealedValue(iv, ciphertext))
        val array = JSONArray(String(plaintext, StandardCharsets.UTF_8))
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            MemoryEntry(
                id = item.getString("id"),
                text = item.getString("text"),
                createdAtEpochMs = item.getLong("createdAt"),
                category = item.optString("category", "general")
            )
        }
    }

    private fun persist(entries: List<MemoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("text", entry.text)
                put("createdAt", entry.createdAtEpochMs)
                put("category", entry.category)
            })
        }
        val sealed = vault.encrypt(array.toString().toByteArray(StandardCharsets.UTF_8))
        val wrapper = JSONObject().apply {
            put("iv", Base64.encodeToString(sealed.iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(sealed.ciphertext, Base64.NO_WRAP))
        }
        check(preferences.edit().putString(KEY_PAYLOAD, wrapper.toString()).commit()) {
            "Unable to persist encrypted memory."
        }
    }

    private companion object {
        const val KEY_PAYLOAD = "encrypted_payload"
    }
}
