package com.deadshot.ai

import com.deadshot.ai.core.memory.MemoryBackupCodec
import com.deadshot.ai.core.memory.MemoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MemoryBackupCodecTest {
    private val passphrase = "correct horse battery staple".toCharArray()
    private val entries = listOf(
        MemoryEntry("memory-001", "Remember the project architecture.", 1_700_000_000_000L, "project"),
        MemoryEntry("memory-002", "Use explicit approval for sensitive actions.", 1_700_000_000_100L, "preference")
    )

    @Test
    fun encryptedBackupRoundTrips() {
        val encoded = MemoryBackupCodec.encode(entries, passphrase)
        assertEquals(entries, MemoryBackupCodec.decode(encoded, passphrase))
    }

    @Test
    fun wrongPassphraseCannotDecryptBackup() {
        val encoded = MemoryBackupCodec.encode(entries, passphrase)
        assertThrows(Exception::class.java) {
            MemoryBackupCodec.decode(encoded, "a different long passphrase".toCharArray())
        }
    }

    @Test
    fun rejectsShortPassphraseAndDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) {
            MemoryBackupCodec.encode(entries, "short".toCharArray())
        }
        assertThrows(IllegalArgumentException::class.java) {
            MemoryBackupCodec.encode(listOf(entries[0], entries[0]), passphrase)
        }
    }
}
