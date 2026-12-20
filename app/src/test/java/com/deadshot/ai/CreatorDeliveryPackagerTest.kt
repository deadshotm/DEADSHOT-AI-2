package com.deadshot.ai

import com.deadshot.ai.core.workflow.CreatorDeliveryInput
import com.deadshot.ai.core.workflow.CreatorDeliveryPackager
import com.deadshot.ai.core.media.CreatorVideoFacts
import com.deadshot.ai.core.media.CreatorVideoMediaProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class CreatorDeliveryPackagerTest {
    private fun withTempDirectory(block: (File) -> Unit) {
        val root = Files.createTempDirectory("deadshot-delivery").toFile()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun mp4(file: File) {
        file.writeBytes(byteArrayOf(0, 0, 0, 16) + "ftypisom".toByteArray() + ByteArray(20))
    }

    private fun png(file: File) {
        file.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(12))
    }

    private fun validInput(root: File, thumbnailCount: Int = 3): CreatorDeliveryInput {
        val documentary = File(root, "source-documentary.mp4").apply(::mp4)
        val shorts = (1..3).map { index ->
            File(root, "source-short-$index.mp4").apply(::mp4)
        }
        val metadata = File(root, "meta.txt").apply {
            writeText("Main documentary: title, description, hashtags, sources\nShorts 1-3: titles, descriptions, hashtags, sources", Charsets.UTF_8)
        }
        val thumbnails = (1..thumbnailCount).map { index ->
            File(root, "thumb-$index.png").apply(::png)
        }
        return CreatorDeliveryInput(documentary, shorts, metadata, thumbnails)
    }

 
    @Test(expected = IllegalArgumentException::class)
    fun rejectsVideosAboveTwoK() = withTempDirectory { root ->
        runBlocking {
            CreatorDeliveryPackager(
                CompatibleVideoProbe(width = 3840, height = 2160)
            ).packageDelivery(validInput(root), File(root, "delivery.zip"))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonH264Output() = withTempDirectory { root ->
        runBlocking {
            CreatorDeliveryPackager(
                CompatibleVideoProbe(videoMime = "video/hevc")
            ).packageDelivery(validInput(root), File(root, "delivery.zip"))
        }
    }

    private class CompatibleVideoProbe(
        private val width: Int = 1920,
        private val height: Int = 1080,
        private val videoMime: String = "video/avc"
    ) : CreatorVideoMediaProbe {
        override fun inspect(file: File) = CreatorVideoFacts(
            width = width,
            height = height,
            durationMillis = 60_000,
            videoMime = videoMime,
            audioMime = "audio/mp4a-latm",
            audioSampleRate = 48_000,
            audioChannelCount = 2,
            frameRate = 30
        )
    }

    @Test
    fun packagesExactlyRequestedDeliverablesAndReturnsChecksum() = withTempDirectory { root ->
        val output = File(root, "The-Cosmic-Lens-Delivery.zip")
        val result = runBlocking {
            CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(validInput(root), output)
        }

        assertTrue(output.isFile && output.length() > 0L)
        assertEquals(8, result.entryNames.size)
        assertEquals(64, result.archiveSha256.length)
        ZipFile(output).use { zip ->
            assertEquals(8, zip.size())
            assertTrue(zip.getEntry("documentary/final-documentary.mp4") != null)
            assertTrue(zip.getEntry("shorts/short-03.mp4") != null)
            assertTrue(zip.getEntry("Creator-Metadata.txt") != null)
            assertTrue(zip.getEntry("thumbnails/thumbnail-03.png") != null)
        }
    }

    @Test
    fun preservesExistingPartFileWhileCreatingFinalArchive() = withTempDirectory { root ->
        val input = validInput(root)
        val ownerFile = File(root, "delivery.zip.part").apply {
            writeText("owner data that must not be removed", Charsets.UTF_8)
        }
        val output = File(root, "delivery.zip")

        val result = runBlocking {
            CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(input, output)
        }

        assertTrue(output.isFile)
        assertEquals("owner data that must not be removed", ownerFile.readText(Charsets.UTF_8))
        assertEquals(8, result.entryNames.size)
        assertTrue(root.listFiles().orEmpty().none {
            it.name.startsWith(".delivery.zip.") && it.name.endsWith(".part")
        })
    }

    @Test
    fun acceptsFiveThumbnailOptions() = withTempDirectory { root ->
        val result = runBlocking {
            CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(
                validInput(root, thumbnailCount = 5),
                File(root, "delivery.zip")
            )
        }
        assertEquals(10, result.entryNames.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongShortCount() = withTempDirectory { root ->
        val input = validInput(root).copy(shorts = emptyList())
        runBlocking { CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(input, File(root, "delivery.zip")) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedThumbnailCount() = withTempDirectory { root ->
        runBlocking {
            CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(
                validInput(root, thumbnailCount = 4),
                File(root, "delivery.zip")
            )
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFakeMp4WithoutContainerSignature() = withTempDirectory { root ->
        val input = validInput(root)
        input.finalDocumentary.writeText("not a video")
        runBlocking { CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(input, File(root, "delivery.zip")) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedThumbnailExtensionAndBytes() = withTempDirectory { root ->
        val input = validInput(root)
        input.thumbnails.first().writeText("not a png")
        runBlocking { CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(input, File(root, "delivery.zip")) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsReusedFileForMultipleRoles() = withTempDirectory { root ->
        val input = validInput(root).copy(shorts = listOf(validInput(root).finalDocumentary, File(root, "x.mp4"), File(root, "y.mp4")))
        mp4(input.shorts[1])
        mp4(input.shorts[2])
        runBlocking { CreatorDeliveryPackager(CompatibleVideoProbe()).packageDelivery(input, File(root, "delivery.zip")) }
    }
}
