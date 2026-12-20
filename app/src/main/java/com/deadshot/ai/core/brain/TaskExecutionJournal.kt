package com.deadshot.ai.core.brain

import android.content.Context
import android.util.Base64
import com.deadshot.ai.core.security.SecureVault
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

data class TaskJournalEntry(
    val taskId: String, val instruction: String, val skillId: String,
    val actionKind: String, val sensitivity: String, val status: String,
    val message: String, val updatedAtEpochMs: Long
) {
    val requiresOwnerReviewAfterRestart: Boolean get() = status == TaskStatus.RUNNING.name
}

interface TaskExecutionJournal {
    fun record(task: BrainTask, status: TaskStatus, message: String, nowEpochMs: Long = System.currentTimeMillis())
    fun list(): List<TaskJournalEntry>
}

/** Encrypted, bounded journal for general Jarvis tasks. It never auto-replays work. */
class EncryptedTaskExecutionJournal(
    context: Context,
    private val vault: SecureVault = SecureVault("deadshot.task.journal.v1")
) : TaskExecutionJournal {
    private val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    override fun record(task: BrainTask, status: TaskStatus, message: String, nowEpochMs: Long) {
        require(task.id.matches(Regex("[A-Za-z0-9._-]{1,96}"))) { "Task journal ID is invalid." }
        require(task.instruction.length <= MAX_INSTRUCTION_CHARS) { "Task journal instruction is too long." }
        val entries = readAll().filterNot { it.taskId == task.id }.toMutableList()
        entries += TaskJournalEntry(task.id, task.instruction, task.skillId, task.actionKind.name,
            task.sensitivity.name, status.name, message.take(MAX_MESSAGE_CHARS), nowEpochMs)
        persist(entries.sortedByDescending { it.updatedAtEpochMs }.take(MAX_ENTRIES))
    }

    @Synchronized
    override fun list(): List<TaskJournalEntry> = readAll().sortedByDescending { it.updatedAtEpochMs }

    private fun readAll(): List<TaskJournalEntry> {
        val encoded = preferences.getString(KEY_PAYLOAD, null) ?: return emptyList()
        val wrapper = JSONObject(encoded)
        require(wrapper.optInt("schema_version", -1) == SCHEMA_VERSION) { "Task journal version is unsupported." }
        val iv = Base64.decode(wrapper.getString("iv"), Base64.NO_WRAP)
        val ciphertext = Base64.decode(wrapper.getString("data"), Base64.NO_WRAP)
        val plaintext = vault.decrypt(SecureVault.SealedValue(iv, ciphertext))
        val array = JSONArray(String(plaintext, StandardCharsets.UTF_8))
        require(array.length() <= MAX_ENTRIES) { "Task journal exceeds its entry limit." }
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            TaskJournalEntry(item.getString("id"), item.getString("instruction"),
                item.getString("skill_id"), item.getString("action_kind"),
                item.getString("sensitivity"), item.getString("status"),
                item.optString("message"), item.getLong("updated_at"))
        }
    }

    private fun persist(entries: List<TaskJournalEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().put("id", entry.taskId).put("instruction", entry.instruction)
                .put("skill_id", entry.skillId).put("action_kind", entry.actionKind)
                .put("sensitivity", entry.sensitivity).put("status", entry.status)
                .put("message", entry.message).put("updated_at", entry.updatedAtEpochMs))
        }
        val sealed = vault.encrypt(array.toString().toByteArray(StandardCharsets.UTF_8))
        val wrapper = JSONObject().put("schema_version", SCHEMA_VERSION)
            .put("iv", Base64.encodeToString(sealed.iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(sealed.ciphertext, Base64.NO_WRAP))
        check(preferences.edit().putString(KEY_PAYLOAD, wrapper.toString()).commit()) {
            "Unable to persist encrypted task journal."
        }
    }

    private companion object {
        const val PREFS = "deadshot_encrypted_task_journal"
        const val KEY_PAYLOAD = "encrypted_payload"
        const val SCHEMA_VERSION = 1
        const val MAX_ENTRIES = 50
        const val MAX_INSTRUCTION_CHARS = 16_000
        const val MAX_MESSAGE_CHARS = 2_000
    }
}
