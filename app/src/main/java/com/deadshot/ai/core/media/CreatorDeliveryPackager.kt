package com.deadshot.ai.core.media

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class CreatorDeliveryPackageRequest(
    val finalDocumentary: File,
    val shorts: List<File>,
    val metadataText: String,
    val thumbnailOptions: List<File>,
    val videoQaReceipts: List<CreatorIndependentMediaQaReceipt>
)

data class CreatorDeliveryPackageReceipt(
    val archive: File,
    val entryNames: List<String>,
    val sha256: String,
    val byteCount: Long
)

/** Builds the exact owner-requested delivery ZIP; no project/intermediate files are included. */
class CreatorDeliveryPackager(private val maxPackageBytes: Long = 8L * 1024L * 1024L * 1024L) {
    fun packageFinal(request: CreatorDeliveryPackageRequest, destination: File): CreatorDeliveryPackageReceipt {
        require(request.finalDocumentary.isFile && request.finalDocumentary.canRead()) { "Final documentary video is missing." }
        require(request.shorts.size == 3 && request.shorts.all { it.isFile && it.canRead() }) { "Exactly three readable Shorts videos are required." }
        require(request.thumbnailOptions.size == 3 || request.thumbnailOptions.size == 5) { "Exactly three or five thumbnail options are required." }
        require(request.thumbnailOptions.all { it.isFile && it.canRead() }) { "One or more thumbnail files are missing." }
        val videoInputs = listOf(request.finalDocumentary) + request.shorts
        require(request.videoQaReceipts.size == 4 && request.videoQaReceipts.all { it.passed && it.issues.isEmpty() }) {
            "Independent media QA must pass for the documentary and all three Shorts before packaging."
        }
        val receiptsByPath = request.videoQaReceipts.associateBy { it.file.canonicalPath }
        require(receiptsByPath.size == 4 && videoInputs.all { input ->
            val receipt = receiptsByPath[input.canonicalPath]
            receipt != null && receipt.file.isFile && sha256(input).equals(receipt.sha256, ignoreCase = true)
        }) { "Every packaged video must have a matching independent QA receipt and unchanged SHA-256." }
        require(request.metadataText.isNotBlank() && request.metadataText.length <= 200_000) { "A complete metadata/references TXT is required." }
        val requiredSections = listOf("MAIN DOCUMENTARY", "SHORT 1", "SHORT 2", "SHORT 3", "REFERENCES")
        require(requiredSections.all { request.metadataText.contains(it, ignoreCase = true) }) {
            "Metadata TXT must contain the main documentary, all three Shorts and references sections."
        }
        val inputs = listOf(request.finalDocumentary) + request.shorts + request.thumbnailOptions
        require(inputs.map { it.canonicalPath }.distinct().size == inputs.size) { "Duplicate input files are not allowed." }
        require(maxPackageBytes > 0L) { "Delivery package size limit must be positive." }
        val metadataBytes = request.metadataText.toByteArray(Charsets.UTF_8)
        val inputBytes = inputs.fold(metadataBytes.size.toLong()) { total, file ->
            Math.addExact(total, file.length())
        }
        require(inputBytes <= maxPackageBytes) {
            "Delivery inputs exceed the package size limit before compression."
        }
        val receiptByPath = receiptsByPath
        val parent = destination.canonicalFile.parentFile ?: error("Invalid destination path.")
        require(parent.exists() || parent.mkdirs()) { "Could not create delivery directory." }
        require(inputs.none { it.canonicalFile == destination.canonicalFile }) { "Archive cannot overwrite an input file." }
        val safePrefix = destination.name.take(40).let { if (it.length >= 3) it else "delivery" }
        // Unique sibling temp files prevent concurrent exports from truncating each other
        // or deleting a pre-existing owner file with a predictable .part name.
        val temp = File.createTempFile(".$safePrefix.", ".part", parent)
        val names = mutableListOf<String>()
        try {
            FileOutputStream(temp).use { fileOutput ->
                ZipOutputStream(fileOutput).use { zip ->
                fun add(file: File, entryName: String, expectedSha256: String? = null) {
                    require(entryName !in names) { "Duplicate package entry." }
                    zip.putNextEntry(ZipEntry(entryName).apply { time = 0L })
                    val digest = expectedSha256?.let { MessageDigest.getInstance("SHA-256") }
                    FileInputStream(file).use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest?.update(buffer, 0, count)
                            zip.write(buffer, 0, count)
                        }
                    }
                    val copiedHash = digest?.digest()?.joinToString("") { "%02x".format(it) }
                    require(expectedSha256 == null || copiedHash?.equals(expectedSha256, ignoreCase = true) == true) {
                        "A video changed while it was being packaged; delivery was aborted."
                    }
                    zip.closeEntry(); names += entryName
                }
                add(request.finalDocumentary, "documentary/final-documentary.mp4",
                    receiptByPath.getValue(request.finalDocumentary.canonicalPath).sha256)
                request.shorts.forEachIndexed { index, file ->
                    add(file, "shorts/short-${index + 1}.mp4", receiptByPath.getValue(file.canonicalPath).sha256)
                }
                zip.putNextEntry(ZipEntry("metadata-and-references.txt").apply { time = 0L })
                zip.write(metadataBytes)
                zip.closeEntry(); names += "metadata-and-references.txt"
                request.thumbnailOptions.forEachIndexed { index, file ->
                    val ext = file.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: "img"
                    add(file, "thumbnails/thumbnail-${index + 1}.$ext")
                }
                zip.finish()
                zip.flush()
                fileOutput.fd.sync()
                }
            }
            require(temp.length() in 1..maxPackageBytes) { "Delivery archive is empty or exceeds the package size limit." }
            val hash = sha256(temp)
            try {
                Files.move(temp.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                // Same-directory fallback still publishes only the fully closed and verified ZIP.
                Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return CreatorDeliveryPackageReceipt(destination, names.toList(), hash, destination.length())
        } catch (error: Exception) {
            temp.delete()
            throw error
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
