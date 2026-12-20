package com.deadshot.ai

import com.deadshot.ai.core.io.CancellableFileDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class CancellableFileDigestTest {
    @Test
    fun computesExpectedSha256ForSmallFile() = runBlocking {
        val file = File.createTempFile("deadshot-digest", ".txt")
        try {
            file.writeText("abc", Charsets.UTF_8)
            val expected = MessageDigest.getInstance("SHA-256")
                .digest("abc".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            assertEquals(expected, CancellableFileDigest.sha256(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun rejectsHashingWhenCallerCoroutineIsAlreadyCancelled() = runBlocking {
        val file = File.createTempFile("deadshot-digest-cancelled", ".bin")
        try {
            file.writeBytes(ByteArray(8_192))
            val cancelledJob = Job().also { it.cancel(CancellationException("owner cancelled verification")) }
            var cancelled = false
            try {
                withContext(cancelledJob) { CancellableFileDigest.sha256(file) }
            } catch (_: CancellationException) {
                cancelled = true
            }
            org.junit.Assert.assertTrue(cancelled)
        } finally {
            file.delete()
        }
    }
}
