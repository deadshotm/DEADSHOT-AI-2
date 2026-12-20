package com.deadshot.ai.core.workflow

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.deadshot.ai.core.media.AndroidCreatorVideoMediaProbe
import com.deadshot.ai.core.media.CreatorVideoMediaProbe
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.Deflater
import java.util.zip.ZipOutputStream

data class CreatorDeliveryInput(
    val finalDocumentary: File,
    val shorts: List<File>,
    val metadataText: File,
    val thumbnails: List<File>
)

data class CreatorDeliveryResult(
    val archive: File,
    val archiveSizeBytes: Long,
    val archiveSha256: String,
    val entryNames: List<String>
)

/**
 * Strict final-package creator. It accepts only already-rendered, real files
 * and writes exactly the requested deliverables—never temporary project files.
 * It does not render, synthesize or fabricate missing media.
 */
class CreatorDeliveryPackager(
    private val mediaProbe: CreatorVideoMediaProbe = AndroidCreatorVideoMediaProbe()
) {
    suspend fun packageDelivery(
        input: CreatorDeliveryInput,
        destination: File
    ): CreatorDeliveryResult = withContext(Dispatchers.IO) {
        val entries = validateAndMap(input)
        val canonicalInputs = entries.map { it.first.canonicalFile }
        val output = destination.canonicalFile
        require(output.extension.equals("zip", ignoreCase = true)) {
            "Final delivery archive must use the .zip extension."
        }
        require(output !in canonicalInputs) { "Archive destination cannot replace a source asset." }
        val parent = output.parentFile ?: throw IOException("Invalid final archive destination.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create final delivery directory.")
        }
        require(parent.isDirectory && parent.canWrite()) { "Final delivery directory is not writable." }

        val expectedSizes = entries.associate { (file, name) -> name to file.length() }
        val totalInputBytes = expectedSizes.values.sum()
        require(totalInputBytes <= MAX_TOTAL_INPUT_BYTES) {
            "Delivery inputs exceed the supported 3.5 GiB packaging limit."
        }
        require(parent.usableSpace >= totalInputBytes + MINIMUM_FREE_SPACE_BYTES) {
            "Not enough free storage to create a ZIP copy. Keep at least 256 MiB beyond the package size."
        }

        // Never delete a predictable *.part path: it may be an unrelated owner file.
        // A unique sibling temp file is owned solely by this packaging attempt.
        val temporary = File.createTempFile(".${output.name}.", ".part", parent)
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporary))).use { zip ->
                // MP4 and image formats are already compressed; avoid expensive recompression on mobile.
                zip.setLevel(Deflater.NO_COMPRESSION)
                entries.forEach { (source, entryName) ->
                    currentCoroutineContext().ensureActive()
                    val entry = ZipEntry(entryName).apply { time = 0L }
                    zip.putNextEntry(entry)
                    BufferedInputStream(FileInputStream(source)).use { inputStream ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = inputStream.read(buffer)
                            if (read < 0) break
                            zip.write(buffer, 0, read)
                        }
                    }
                    zip.closeEntry()
                }
                zip.finish()
            }

            currentCoroutineContext().ensureActive()
            val expectedNames = entries.map { it.second }.sorted()
            val actualNames = ZipFile(temporary).use { archive ->
                val zipEntries = archive.entries().asSequence().toList()
                val names = zipEntries.map { it.name }.sorted()
                require(names == expectedNames) {
                    "ZIP validation failed: the archive does not contain exactly the required deliverables."
                }
                zipEntries.forEach { entry ->
                    val expectedSize = expectedSizes[entry.name]
                        ?: throw IOException("ZIP contains an unexpected entry: ${entry.name}")
                    require(entry.size == expectedSize) {
                        "ZIP entry size does not match its source: ${entry.name}"
                    }
                    var verifiedBytes = 0L
                    archive.getInputStream(entry).use { stream ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = stream.read(buffer)
                            if (read < 0) break
                            verifiedBytes += read
                            require(verifiedBytes <= expectedSize) {
                                "ZIP entry is larger than its source: ${entry.name}"
                            }
                        }
                    }
                    require(verifiedBytes == expectedSize) {
                        "ZIP entry is truncated: ${entry.name}"
                    }
                }
                names
            }

            try {
                Files.move(
                    temporary.toPath(),
                    output.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: Exception) {
                Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }

            CreatorDeliveryResult(
                archive = output,
                archiveSizeBytes = output.length(),
                archiveSha256 = sha256(output),
                entryNames = expectedNames
            )
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    private fun validateAndMap(input: CreatorDeliveryInput): List<Pair<File, String>> {
        require(input.shorts.size == REQUIRED_SHORTS) {
            "Exactly three completed Shorts videos are required."
        }
        require(input.thumbnails.size == 3 || input.thumbnails.size == 5) {
            "Provide exactly three or five completed thumbnail options."
        }

        val files = listOf(input.finalDocumentary) + input.shorts + input.metadataText + input.thumbnails
        require(files.all { it.isFile && it.length() > 0L && it.canRead() }) {
            "Every delivery asset must be an existing, readable, non-empty file."
        }
        val canonicalPaths = files.map { it.canonicalPath }
        require(canonicalPaths.distinct().size == canonicalPaths.size) {
            "One source file cannot be reused for multiple delivery items."
        }

        require(input.finalDocumentary.extension.equals("mp4", ignoreCase = true)) {
            "The long-form documentary must be an MP4 file."
        }
        require(input.shorts.all { it.extension.equals("mp4", ignoreCase = true) }) {
            "All three Shorts must be MP4 files."
        }
        input.shorts.forEach(::requireMp4Signature)
        requireMp4Signature(input.finalDocumentary)
        (listOf(input.finalDocumentary) + input.shorts).forEach(::requireMediaCompatible)

        require(input.metadataText.extension.equals("txt", ignoreCase = true)) {
            "Metadata and references must be supplied as one .txt file."
        }
        require(input.metadataText.length() <= MAX_METADATA_BYTES) {
            "Metadata TXT is larger than the supported 1 MiB limit."
        }
        validateUtf8Text(input.metadataText)

        val thumbnailEntries = input.thumbnails.mapIndexed { index, file ->
            val extension = file.extension.lowercase()
            require(extension in ALLOWED_THUMBNAIL_EXTENSIONS) {
                "Thumbnail ${index + 1} must be PNG, JPEG or WebP."
            }
            requireImageSignature(file, extension)
            file to "thumbnails/thumbnail-${(index + 1).toString().padStart(2, '0')}.${normalizedExtension(extension)}"
        }

        return buildList {
            add(input.finalDocumentary to "documentary/final-documentary.mp4")
            input.shorts.forEachIndexed { index, file ->
                add(file to "shorts/short-${(index + 1).toString().padStart(2, '0')}.mp4")
            }
            add(input.metadataText to "Creator-Metadata.txt")
            addAll(thumbnailEntries)
        }
    }

 
    private fun requireMediaCompatible(file: File) {
        val facts = mediaProbe.inspect(file)
        val longEdge = maxOf(facts.width, facts.height)
        val shortEdge = minOf(facts.width, facts.height)
        require(facts.width > 0 && facts.height > 0 && longEdge <= MAX_VIDEO_LONG_EDGE && shortEdge <= MAX_VIDEO_SHORT_EDGE) {
            "${file.name} exceeds the 2K export ceiling (2560×1440 landscape or 1440×2560 portrait)."
        }
        require(facts.durationMillis > 0L) { "${file.name} has no valid video duration." }
        require(facts.videoMime == "video/avc") {
            "${file.name} must use H.264/AVC video for target-phone compatibility."
        }
        require(facts.audioMime == "audio/mp4a-latm") {
            "${file.name} must contain an AAC audio track."
        }
        require(facts.audioSampleRate in setOf(44_100, 48_000) && facts.audioChannelCount in 1..2) {
            "${file.name} must use 44.1 or 48 kHz mono/stereo AAC audio."
        }
        if (facts.frameRate > 0) {
            require(facts.frameRate in MIN_FRAME_RATE..MAX_FRAME_RATE) {
                "${file.name} must use a frame rate between 24 and 60 fps."
            }
        }
    }

    private fun requireMp4Signature(file: File) {
        val header = ByteArray(12)
        FileInputStream(file).use { input ->
            require(input.read(header) == header.size && String(header, 4, 4, Charsets.US_ASCII) == "ftyp") {
                "File ${file.name} does not contain an ISO-BMFF/MP4 file signature."
            }
        }
    }

    private fun requireImageSignature(file: File, extension: String) {
        val header = ByteArray(12)
        FileInputStream(file).use { input ->
            val read = input.read(header)
            val valid = when (extension) {
                "jpg", "jpeg" -> read >= 3 &&
                    header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()
                "png" -> read >= 8 && header.copyOfRange(0, 8).contentEquals(
                    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                )
                "webp" -> read >= 12 &&
                    String(header, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                    String(header, 8, 4, Charsets.US_ASCII) == "WEBP"
                else -> false
            }
            require(valid) { "File ${file.name} does not match its declared image format." }
        }
    }

    private fun validateUtf8Text(file: File) {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        FileInputStream(file).use { input ->
            val bytes = input.readBytes()
            val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
            require(text.isNotBlank()) { "Metadata TXT cannot be blank." }
        }
    }

    private fun normalizedExtension(extension: String): String =
        if (extension == "jpeg") "jpg" else extension

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val REQUIRED_SHORTS = 3
        const val MAX_METADATA_BYTES = 1024L * 1024L
        const val MAX_TOTAL_INPUT_BYTES = 3_758_096_384L // 3.5 GiB
        const val MINIMUM_FREE_SPACE_BYTES = 256L * 1024L * 1024L
        const val COPY_BUFFER_BYTES = 128 * 1024
        const val MAX_VIDEO_LONG_EDGE = 2_560
        const val MAX_VIDEO_SHORT_EDGE = 1_440
        const val MIN_FRAME_RATE = 24
        const val MAX_FRAME_RATE = 60
        val ALLOWED_THUMBNAIL_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
