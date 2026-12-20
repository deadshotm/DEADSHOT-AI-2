package com.deadshot.ai.core.io

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * SHA-256 over a local file with cooperative cancellation between bounded reads.
 * Important for large model files on mobile: a 1+ GiB verification must not
 * keep an abandoned download/load coroutine busy until the whole hash finishes.
 */
object CancellableFileDigest {
    suspend fun sha256(file: File, bufferBytes: Int = DEFAULT_BUFFER_BYTES): String {
        require(bufferBytes in 4_096..1_048_576) { "Digest buffer size is outside the safe range." }
        if (!file.isFile) throw IOException("Cannot hash a missing file: ${file.name}")
        val context = currentCoroutineContext()
        context.ensureActive()
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(bufferBytes)
            while (true) {
                context.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        context.ensureActive()
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val DEFAULT_BUFFER_BYTES = 256 * 1024
}
