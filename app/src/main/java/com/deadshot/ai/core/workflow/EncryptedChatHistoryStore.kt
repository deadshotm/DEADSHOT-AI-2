package com.deadshot.ai.core.workflow

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

data class ChatHistoryMessage(
    val id: String,
    val role: String,
    val content: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val includeInModelContext: Boolean = true
)

data class ChatConversation(
    val id: String,
    val title: String,
    val messages: List<ChatHistoryMessage>,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val archived: Boolean = false,
    val deletedAtEpochMs: Long? = null
)

/**
 * ChatGPT-style local conversation history: every turn is persisted automatically,
 * encrypted at rest, searchable, reopenable, archivable, restorable and deletable.
 * This is device-local storage; it does not imply cloud sync across devices.
 */
class EncryptedChatHistoryStore(
    rootDirectory: File,
    private val protector: CreatorProjectDataProtector
) {
    private val directory = File(rootDirectory, "conversations")

    init { ensureDirectory(directory) }

    @Synchronized
    fun upsert(conversation: ChatConversation): ChatConversation {
        validate(conversation)
        val recordFile = fileFor(conversation.id)
        val existing = read(conversation.id)
        if (recordFile.isFile && existing == null) {
            throw IOException("An existing conversation record could not be authenticated. Its data was preserved.")
        }
        if (existing == null && files().size >= MAX_CONVERSATIONS) {
            throw IOException("Conversation history is full. Archive or permanently delete older conversations.")
        }
        val now = System.currentTimeMillis()
        val normalized = conversation.copy(
            title = conversation.title.trim().take(MAX_TITLE_CHARS).ifBlank { "New conversation" },
            messages = boundedMessages(if (existing != null && existing.messages.size > conversation.messages.size) existing.messages else conversation.messages),
            createdAtEpochMs = existing?.createdAtEpochMs ?: conversation.createdAtEpochMs,
            updatedAtEpochMs = now
        )
        write(normalized)
        return normalized
    }

    @Synchronized
    fun get(id: String): ChatConversation? = read(id)

    @Synchronized
    fun list(includeArchived: Boolean = false, includeDeleted: Boolean = false): List<ChatConversation> =
        files().mapNotNull(::readFile)
            .filter { includeDeleted || it.deletedAtEpochMs == null }
            .filter { includeArchived || !it.archived }
            .sortedByDescending { it.updatedAtEpochMs }

    @Synchronized
    fun search(query: String, includeArchived: Boolean = false): List<ChatConversation> {
        val needle = query.trim()
        if (needle.isBlank()) return list(includeArchived)
        return list(includeArchived).filter { conversation ->
            conversation.title.contains(needle, true) ||
                conversation.messages.any { it.content.contains(needle, true) }
        }
    }

    @Synchronized
    fun archive(id: String): Boolean = mutate(id) { it.copy(archived = true) }

    @Synchronized
    fun restore(id: String): Boolean = mutate(id) { it.copy(archived = false, deletedAtEpochMs = null) }

    @Synchronized
    fun delete(id: String): Boolean = mutate(id) { it.copy(deletedAtEpochMs = System.currentTimeMillis()) }

    @Synchronized
    fun permanentlyDelete(id: String): Boolean {
        val file = fileFor(id)
        if (!file.isFile) return false
        if (!file.delete()) throw IOException("Could not permanently delete the conversation.")
        return true
    }

    private fun mutate(id: String, transform: (ChatConversation) -> ChatConversation): Boolean {
        val current = read(id) ?: return false
        write(transform(current).copy(updatedAtEpochMs = System.currentTimeMillis()))
        return true
    }

    private fun validate(value: ChatConversation) {
        require(value.id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Conversation ID is invalid." }
        require(value.title.length <= MAX_TITLE_CHARS) { "Conversation title is too long." }
        require(value.messages.size <= MAX_MESSAGES) { "Conversation contains too many messages." }
        require(value.messages.all {
            it.id.matches(Regex("[A-Za-z0-9._-]{1,64}")) &&
                it.role in setOf("user", "assistant", "system") &&
                it.content.length <= MAX_MESSAGE_CHARS
        }) { "Conversation message is invalid or exceeds the storage limit." }
    }

    private fun boundedMessages(source: List<ChatHistoryMessage>): List<ChatHistoryMessage> {
        val retained = ArrayDeque<ChatHistoryMessage>()
        var totalBytes = 0
        source.takeLast(MAX_MESSAGES).asReversed().forEach { message ->
            val bounded = message.copy(content = message.content.take(MAX_MESSAGE_CHARS))
            val byteCount = bounded.content.toByteArray(Charsets.UTF_8).size
            if (totalBytes + byteCount <= MAX_TOTAL_MESSAGE_BYTES) {
                retained.addFirst(bounded)
                totalBytes += byteCount
            }
        }
        return retained.toList()
    }

    private fun write(value: ChatConversation) {
        val messages = JSONArray()
        value.messages.forEach { message ->
            messages.put(JSONObject()
                .put("id", message.id)
                .put("role", message.role)
                .put("content", message.content)
                .put("created_at", message.createdAtEpochMs)
                .put("include_context", message.includeInModelContext))
        }
        val json = JSONObject()
            .put("id", value.id)
            .put("title", value.title)
            .put("messages", messages)
            .put("created_at", value.createdAtEpochMs)
            .put("updated_at", value.updatedAtEpochMs)
            .put("archived", value.archived)
            .put("deleted_at", value.deletedAtEpochMs ?: JSONObject.NULL)
        val plaintext = json.toString().toByteArray(Charsets.UTF_8)
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) { "Conversation exceeds the encrypted storage budget." }
        atomicWrite(fileFor(value.id), protector.encrypt(plaintext))
    }

    private fun read(id: String): ChatConversation? = readFile(fileFor(id))

    private fun readFile(file: File): ChatConversation? = runCatching {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        val json = JSONObject(String(protector.decrypt(file.readBytes()), Charsets.UTF_8))
        val messagesJson = json.optJSONArray("messages") ?: JSONArray()
        val messages = (0 until messagesJson.length()).mapNotNull { index ->
            val item = messagesJson.optJSONObject(index) ?: return@mapNotNull null
            ChatHistoryMessage(
                id = item.optString("id"),
                role = item.optString("role"),
                content = item.optString("content"),
                createdAtEpochMs = item.optLong("created_at"),
                includeInModelContext = item.optBoolean("include_context", true)
            )
        }
        ChatConversation(
            id = json.getString("id"),
            title = json.optString("title", "Conversation"),
            messages = messages,
            createdAtEpochMs = json.optLong("created_at"),
            updatedAtEpochMs = json.optLong("updated_at"),
            archived = json.optBoolean("archived", false),
            deletedAtEpochMs = if (json.isNull("deleted_at")) null else json.optLong("deleted_at")
        )
    }.getOrNull()

    private fun fileFor(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Conversation ID is invalid." }
        return File(directory, "$id.json")
    }

    private fun files(): List<File> = directory.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()

    private fun atomicWrite(destination: File, bytes: ByteArray) {
        val temp = File.createTempFile(".${destination.name}.", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes); out.flush(); out.fd.sync()
            }
            try {
                Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun ensureDirectory(file: File) {
        if (!file.exists() && !file.mkdirs()) throw IOException("Could not create encrypted chat history storage.")
        if (!file.isDirectory) throw IOException("Chat history storage path is not a directory.")
    }

    private companion object {
        const val MAX_CONVERSATIONS = 100
        const val MAX_MESSAGES = 40
        const val MAX_TITLE_CHARS = 120
        const val MAX_MESSAGE_CHARS = 5_000
        const val MAX_TOTAL_MESSAGE_BYTES = 150_000
        const val MAX_PLAINTEXT_BYTES = 240_000
        const val MAX_FILE_BYTES = 250_000L
    }
}
