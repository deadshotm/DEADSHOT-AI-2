package com.deadshot.ai

import com.deadshot.ai.core.workflow.ChatConversation
import com.deadshot.ai.core.workflow.ChatHistoryMessage
import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import com.deadshot.ai.core.workflow.EncryptedChatHistoryStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedChatHistoryStoreTest {
    @Test
    fun savesEveryTurnAndSurvivesStoreRecreation() {
        val root = Files.createTempDirectory("deadshot-chat-history").toFile()
        try {
            val first = EncryptedChatHistoryStore(root, TestProtector())
            val conversation = ChatConversation(
                id = "conversation-01",
                title = "A question about Venus",
                messages = listOf(
                    ChatHistoryMessage("m-1", "user", "Why is Venus so hot?"),
                    ChatHistoryMessage("m-2", "assistant", "The atmosphere traps heat.", includeInModelContext = true),
                    ChatHistoryMessage("m-3", "assistant", "Private screen observation", includeInModelContext = false)
                ),
                createdAtEpochMs = 1L,
                updatedAtEpochMs = 1L
            )
            first.upsert(conversation)
            val reopened = EncryptedChatHistoryStore(root, TestProtector()).get("conversation-01")
            assertNotNull(reopened)
            assertEquals("A question about Venus", reopened!!.title)
            assertEquals(listOf("user", "assistant", "assistant"), reopened.messages.map { it.role })
            assertEquals("Why is Venus so hot?", reopened.messages[0].content)
            assertFalse(reopened.messages[2].includeInModelContext)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun supportsSearchArchiveRestoreTrashAndPermanentDelete() {
        val root = Files.createTempDirectory("deadshot-chat-actions").toFile()
        try {
            val store = EncryptedChatHistoryStore(root, TestProtector())
            store.upsert(conversation("chat-venus", "Venus mystery", "Venus has a dense atmosphere."))
            store.upsert(conversation("chat-mars", "Mars rover", "Perseverance explored Mars."))
            assertEquals(1, store.search("dense atmosphere").size)
            assertTrue(store.archive("chat-venus"))
            assertTrue(store.list().none { it.id == "chat-venus" })
            assertTrue(store.list(includeArchived = true).any { it.id == "chat-venus" })
            assertTrue(store.restore("chat-venus"))
            assertTrue(store.delete("chat-venus"))
            assertTrue(store.list().none { it.id == "chat-venus" })
            assertTrue(store.list(includeDeleted = true).any { it.id == "chat-venus" })
            assertTrue(store.permanentlyDelete("chat-venus"))
            assertNull(store.get("chat-venus"))
        } finally { root.deleteRecursively() }
    }

    @Test
    fun keepsRecentMessagesWithinEncryptedByteBudget() {
        val root = Files.createTempDirectory("deadshot-chat-bounds").toFile()
        try {
            val store = EncryptedChatHistoryStore(root, TestProtector())
            val messages = (1..40).map { index ->
                ChatHistoryMessage("m-$index", if (index % 2 == 0) "assistant" else "user", "তথ্য-$index-" + "x".repeat(4_900))
            }
            store.upsert(ChatConversation("chat-bounded", "Bounded conversation", messages, 1L, 1L))
            val saved = store.get("chat-bounded")!!
            assertTrue(saved.messages.size <= 40)
            assertTrue(saved.messages.last().id == "m-40")
            assertTrue(File(root, "conversations/chat-bounded.json").length() < 250_000L)
        } finally { root.deleteRecursively() }
    }

    private fun conversation(id: String, title: String, message: String) = ChatConversation(
        id, title, listOf(ChatHistoryMessage("m-1", "user", message)), 1L, 1L
    )

    private class TestProtector : CreatorProjectDataProtector {
        private val header = byteArrayOf(0x44, 0x53, 0x54, 0x01)
        override fun encrypt(plaintext: ByteArray): ByteArray = header + plaintext.map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            require(ciphertext.size >= header.size && ciphertext.copyOfRange(0, header.size).contentEquals(header))
            return ciphertext.copyOfRange(header.size, ciphertext.size).map { (it.toInt() xor 0x5a).toByte() }.toByteArray()
        }
    }
}
