package com.deadshot.ai.core.memory

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.PBEKeySpec

/** Portable, passphrase-encrypted memory backup. No plaintext export format exists. */
object MemoryBackupCodec {
    private const val SCHEMA_VERSION = 1
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val MAX_BACKUP_CHARS = 1_500_000
    private const val MAX_ENTRIES = 500
    private const val MAX_ENTRY_CHARS = 20_000
    private const val MAX_TOTAL_CHARS = 1_000_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encode(entries: List<MemoryEntry>, passphrase: CharArray): String {
        validatePassphrase(passphrase)
        validateEntries(entries)
        val payload = JSONArray()
        entries.forEach { entry ->
            payload.put(JSONObject().put("id", entry.id).put("text", entry.text)
                .put("created_at", entry.createdAtEpochMs).put("category", entry.category))
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(payload.toString().toByteArray(StandardCharsets.UTF_8))
        val result = JSONObject().put("schema_version", SCHEMA_VERSION)
            .put("kdf", "PBKDF2WithHmacSHA256").put("iterations", ITERATIONS)
            .put("salt", Base64.getEncoder().encodeToString(salt))
            .put("iv", Base64.getEncoder().encodeToString(iv))
            .put("data", Base64.getEncoder().encodeToString(encrypted)).toString()
        require(result.length <= MAX_BACKUP_CHARS) { "Encrypted memory backup exceeds its size limit." }
        return result
    }

    fun decode(encoded: String, passphrase: CharArray): List<MemoryEntry> {
        validatePassphrase(passphrase)
        require(encoded.isNotBlank() && encoded.length <= MAX_BACKUP_CHARS) {
            "Memory backup is empty or too large."
        }
        val wrapper = JSONObject(encoded)
        require(wrapper.length() == 6 && wrapper.optInt("schema_version", -1) == SCHEMA_VERSION) {
            "Memory backup format is unsupported."
        }
        require(wrapper.optString("kdf") == "PBKDF2WithHmacSHA256" &&
            wrapper.optInt("iterations", -1) == ITERATIONS) { "Memory backup security parameters are unsupported." }
        val salt = Base64.getDecoder().decode(wrapper.getString("salt"))
        val iv = Base64.getDecoder().decode(wrapper.getString("iv"))
        val encrypted = Base64.getDecoder().decode(wrapper.getString("data"))
        require(salt.size == SALT_BYTES && iv.size == IV_BYTES && encrypted.size >= 16) {
            "Memory backup cryptographic fields are invalid."
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(AAD)
        val plaintext = cipher.doFinal(encrypted)
        val array = JSONArray(String(plaintext, StandardCharsets.UTF_8))
        require(array.length() <= MAX_ENTRIES) { "Memory backup contains too many entries." }
        val entries = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            MemoryEntry(item.getString("id"), item.getString("text"),
                item.getLong("created_at"), item.getString("category"))
        }
        validateEntries(entries)
        return entries
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun validatePassphrase(passphrase: CharArray) {
        require(passphrase.size in 12..256) { "Use a backup passphrase between 12 and 256 characters." }
    }

    private fun validateEntries(entries: List<MemoryEntry>) {
        require(entries.size <= MAX_ENTRIES) { "Memory backup contains too many entries." }
        require(entries.map { it.id }.toSet().size == entries.size) { "Memory backup contains duplicate IDs." }
        var total = 0
        entries.forEach { entry ->
            require(entry.id.matches(Regex("[A-Za-z0-9._-]{1,96}"))) { "Memory backup contains an invalid ID." }
            require(entry.text.isNotBlank() && entry.text.length <= MAX_ENTRY_CHARS) {
                "Memory backup contains an invalid memory entry."
            }
            require(entry.category.length <= 80 && entry.createdAtEpochMs >= 0L) {
                "Memory backup contains invalid metadata."
            }
            total += entry.text.length + entry.category.length
            require(total <= MAX_TOTAL_CHARS) { "Memory backup content exceeds its size limit." }
        }
    }

    private val AAD = "DEADSHOT-MEMORY-BACKUP-v1".toByteArray(StandardCharsets.UTF_8)
}
