package com.deadshot.ai

import com.deadshot.ai.core.media.CreatorDeliveryPackageRequest
import com.deadshot.ai.core.media.CreatorDeliveryPackager
import com.deadshot.ai.core.media.CreatorIndependentMediaQaReceipt
import com.deadshot.ai.core.media.CreatorMediaQaIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile

class CreatorDeliveryPackageAtomicityTest {
    private fun withDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("deadshot-package-atomic").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun request(root: File): CreatorDeliveryPackageRequest {
        val documentary = File(root, "documentary.mp4").apply { writeBytes(ByteArray(4096) { 1 }) }
        val shorts = (1..3).map { index ->
            File(root, "short-$index.mp4").apply { writeBytes(ByteArray(2048) { index.toByte() }) }
        }
        val thumbnails = (1..3).map { index ->
            File(root, "thumbnail-$index.png").apply { writeBytes(ByteArray(256) { index.toByte() }) }
        }
        val videos = listOf(documentary) + shorts
        val receipts = videos.map { file ->
            CreatorIndependentMediaQaReceipt(file, sha256(file), true, listOf("test hash"), emptyList())
        }
        return CreatorDeliveryPackageRequest(
            finalDocumentary = documentary,
            shorts = shorts,
            metadataText = """
                MAIN DOCUMENTARY
                Title, description and hashtags

                SHORT 1
                SHORT 2
                SHORT 3

                REFERENCES
                https://example.org/source
            """.trimIndent(),
            thumbnailOptions = thumbnails,
            videoQaReceipts = receipts
        )
    }

    @Test
    fun packagesOnlyApprovedFilesAndLeavesNoTemporaryArchive() = withDirectory { root ->
        val destination = File(root, "final-delivery.zip")
        val receipt = CreatorDeliveryPackager().packageFinal(request(root), destination)

        assertTrue(destination.isFile)
        assertEquals(destination.length(), receipt.byteCount)
        assertEquals(8, receipt.entryNames.size)
        assertEquals(sha256(destination), receipt.sha256)
        ZipFile(destination).use { zip ->
            assertEquals(8, zip.size())
            assertTrue(zip.getEntry("documentary/final-documentary.mp4") != null)
            assertTrue(zip.getEntry("shorts/short-1.mp4") != null)
            assertTrue(zip.getEntry("shorts/short-3.mp4") != null)
            assertTrue(zip.getEntry("metadata-and-references.txt") != null)
            assertTrue(zip.getEntry("thumbnails/thumbnail-3.png") != null)
        }
        assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".part") })
    }

    @Test
    fun existingPredictablePartFileIsNeverTouched() = withDirectory { root ->
        val ownerFile = File(root, ".final-delivery.zip.part").apply {
            writeText("owner data", Charsets.UTF_8)
        }
        CreatorDeliveryPackager().packageFinal(request(root), File(root, "final-delivery.zip"))
        assertEquals("owner data", ownerFile.readText(Charsets.UTF_8))
    }

    @Test
    fun failedValidationPreservesPreviouslyPublishedArchive() = withDirectory { root ->
        val destination = File(root, "final-delivery.zip").apply {
            writeText("previous verified delivery", Charsets.UTF_8)
        }
        val invalid = request(root).copy(videoQaReceipts = emptyList())
        val failure = runCatching { CreatorDeliveryPackager().packageFinal(invalid, destination) }
        assertTrue(failure.isFailure)
        assertEquals("previous verified delivery", destination.readText(Charsets.UTF_8))
    }

    @Test
    fun modifiedVideoAfterQaIsRejected() = withDirectory { root ->
        val prepared = request(root)
        prepared.shorts.first().appendBytes(byteArrayOf(9, 8, 7))
        val failure = runCatching {
            CreatorDeliveryPackager().packageFinal(prepared, File(root, "final-delivery.zip"))
        }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun failedQaReceiptIsRejected() = withDirectory { root ->
        val prepared = request(root)
        val failedReceipt = prepared.videoQaReceipts.first().copy(
            passed = false,
            issues = listOf(CreatorMediaQaIssue("TEST_FAILURE", "Rejected in test"))
        )
        val invalid = prepared.copy(videoQaReceipts = listOf(failedReceipt) + prepared.videoQaReceipts.drop(1))
        val failure = runCatching {
            CreatorDeliveryPackager().packageFinal(invalid, File(root, "final-delivery.zip"))
        }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }
}
