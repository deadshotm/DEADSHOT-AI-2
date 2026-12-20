package com.deadshot.ai.core.media

import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Encrypted metadata binding a generated review MP4 to its exact timeline revision.
 * The MP4 itself remains in app-private storage and is hash/probe checked on load.
 */
data class CreatorFinalExportArtifact(
    val projectId: String,
    val timelineSha256: String,
    val previewSha256: String,
    val file: File,
    val sha256: String,
    val width: Int,
    val height: Int,
    val durationMillis: Long,
    val qaChecks: List<String>,
    val createdAtEpochMs: Long
)

/**
 * Encrypted metadata for final MP4s that passed independent media QA.
 * Final files are immutable, hash-addressed project artifacts; a new timeline/preview
 * creates a new filename rather than overwriting an earlier approved export.
 */
class CreatorPreviewArtifactStore(
    privateProjectsDirectory: File,
    private val protector: CreatorProjectDataProtector,
    private val mediaProbe: CreatorVideoMediaProbe = AndroidCreatorVideoMediaProbe()
) {
    private val projectsRoot = privateProjectsDirectory.canonicalFile
    private val root = File(projectsRoot, "preview-approvals")

    init { ensureDirectory(root) }

    @Synchronized
    fun save(artifact: CreatorPreviewArtifact): CreatorPreviewArtifact {
        val directory = previewsDirectory(artifact.projectId)
        requireInside(directory, artifact.file)
        require(artifact.timelineSha256.matches(SHA256_PATTERN)) { "Preview timeline checksum is malformed." }
        require(artifact.file.isFile && artifact.file.canRead() && artifact.file.length() > MIN_PREVIEW_BYTES) {
            "Preview MP4 is missing or incomplete."
        }
        require(sha256(artifact.file).equals(artifact.sha256, ignoreCase = true)) {
            "Preview MP4 checksum does not match the artifact."
        }
        val facts = mediaProbe.inspect(artifact.file)
        require(facts.width == artifact.width && facts.height == artifact.height &&
            facts.durationMillis == artifact.durationMillis &&
            facts.videoMime == "video/avc" && facts.audioMime == "audio/mp4a-latm" &&
            facts.audioSampleRate == 48_000 && facts.audioChannelCount == 2
        ) { "Preview MP4 media facts do not match the generated artifact." }

        val warnings = JSONArray()
        artifact.warnings.take(MAX_WARNINGS).forEach(warnings::put)
        val json = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("project_id", artifact.projectId)
            .put("timeline_sha256", artifact.timelineSha256)
            .put("preview_path", artifact.file.canonicalPath)
            .put("preview_sha256", artifact.sha256)
            .put("width", artifact.width)
            .put("height", artifact.height)
            .put("duration_ms", artifact.durationMillis)
            .put("created_at", artifact.createdAtEpochMs)
            .put("warnings", warnings)
            .toString()
        val encrypted = protector.encrypt(json.toByteArray(Charsets.UTF_8))
        require(encrypted.size in 1..MAX_METADATA_BYTES) { "Preview metadata is empty or oversized." }
        atomicWrite(File(directory, MANIFEST_FILE), encrypted)
        return artifact.copy(file = artifact.file.canonicalFile)
    }

    /**
     * Revoke the current review preview metadata when audio mix assignments change.
     * Old MP4 bytes remain as an unreferenced private artifact; they cannot be approved
     * or loaded as the current preview until a fresh render is saved.
     */
    @Synchronized
    fun invalidatePreview(projectId: String): Boolean {
        val manifest = File(previewsDirectory(projectId), MANIFEST_FILE)
        if (!manifest.exists()) return false
        if (!manifest.delete()) throw IOException("Could not invalidate the stale preview artifact.")
        return true
    }

    @Synchronized
    fun load(projectId: String, expectedTimelineSha256: String): CreatorPreviewArtifact? {
        require(expectedTimelineSha256.matches(SHA256_PATTERN)) { "Expected timeline checksum is malformed." }
        val directory = previewsDirectory(projectId)
        val manifest = File(directory, MANIFEST_FILE)
        if (!manifest.isFile) return null
        require(manifest.length() in 1..MAX_METADATA_BYTES.toLong()) {
            "Preview metadata is empty or oversized."
        }
        val json = JSONObject(String(protector.decrypt(manifest.readBytes()), Charsets.UTF_8))
        require(json.getInt("schema_version") == SCHEMA_VERSION && json.getString("project_id") == projectId) {
            "Preview metadata does not belong to this project."
        }
        val timelineHash = json.getString("timeline_sha256")
        require(timelineHash.matches(SHA256_PATTERN)) { "Saved preview timeline checksum is malformed." }
        if (!timelineHash.equals(expectedTimelineSha256, ignoreCase = true)) return null

        val preview = File(json.getString("preview_path")).canonicalFile
        requireInside(directory, preview)
        require(preview.isFile && preview.canRead() && preview.length() > MIN_PREVIEW_BYTES) {
            "Saved review MP4 is missing or incomplete."
        }
        val digest = json.getString("preview_sha256")
        require(digest.matches(SHA256_PATTERN) && sha256(preview).equals(digest, ignoreCase = true)) {
            "Saved review MP4 failed its SHA-256 check."
        }
        val facts = mediaProbe.inspect(preview)
        val width = json.getInt("width")
        val height = json.getInt("height")
        val duration = json.getLong("duration_ms")
        require(facts.width == width && facts.height == height && facts.durationMillis == duration &&
            facts.videoMime == "video/avc" && facts.audioMime == "audio/mp4a-latm" &&
            facts.audioSampleRate == 48_000 && facts.audioChannelCount == 2
        ) { "Saved review MP4 failed media-probe verification." }
        require(width in 2..2_560 && height in 2..2_560 && duration > 0L) {
            "Saved review MP4 dimensions or duration are outside the supported range."
        }
        val warningArray = json.optJSONArray("warnings") ?: JSONArray()
        val warnings = (0 until warningArray.length()).map { warningArray.getString(it).take(500) }
        return CreatorPreviewArtifact(
            projectId = projectId,
            timelineSha256 = timelineHash,
            file = preview,
            sha256 = digest,
            width = width,
            height = height,
            durationMillis = duration,
            createdAtEpochMs = json.getLong("created_at"),
            warnings = warnings
        )
    }

    @Synchronized
    fun saveFinal(
        projectId: String,
        timelineSha256: String,
        previewSha256: String,
        qa: CreatorIndependentMediaQaReceipt
    ): CreatorFinalExportArtifact {
        require(timelineSha256.matches(SHA256_PATTERN) && previewSha256.matches(SHA256_PATTERN)) {
            "Final export timeline/preview checksum is malformed."
        }
        require(qa.passed && qa.issues.isEmpty() && qa.checks.isNotEmpty()) {
            "Only an independently passed MP4 QA receipt can be persisted as a final export."
        }
        val directory = renderDirectory(projectId)
        requireInside(directory, qa.file)
        require(qa.file.isFile && qa.file.canRead() && qa.file.length() > MIN_PREVIEW_BYTES) {
            "Final MP4 is missing or incomplete."
        }
        require(qa.sha256.matches(SHA256_PATTERN) && sha256(qa.file).equals(qa.sha256, ignoreCase = true)) {
            "Final MP4 checksum does not match its independent QA receipt."
        }
        val facts = mediaProbe.inspect(qa.file)
        require(
            facts.videoMime in setOf("video/avc", "video/h264") &&
                facts.audioMime == "audio/mp4a-latm" &&
                facts.width in 2..2_560 && facts.height in 2..2_560 &&
                maxOf(facts.width, facts.height) <= 2_560 &&
                minOf(facts.width, facts.height) <= 1_440 &&
                facts.durationMillis > 0L &&
                facts.audioSampleRate == 48_000 && facts.audioChannelCount == 2
        ) { "Final MP4 failed the persisted media-probe contract." }

        val artifact = CreatorFinalExportArtifact(
            projectId = projectId,
            timelineSha256 = timelineSha256,
            previewSha256 = previewSha256,
            file = qa.file.canonicalFile,
            sha256 = qa.sha256.lowercase(),
            width = facts.width,
            height = facts.height,
            durationMillis = facts.durationMillis,
            qaChecks = qa.checks.take(MAX_QA_CHECKS),
            createdAtEpochMs = System.currentTimeMillis()
        )
        val json = JSONObject()
            .put("schema_version", FINAL_SCHEMA_VERSION)
            .put("project_id", artifact.projectId)
            .put("timeline_sha256", artifact.timelineSha256)
            .put("preview_sha256", artifact.previewSha256)
            .put("final_path", artifact.file.canonicalPath)
            .put("final_sha256", artifact.sha256)
            .put("width", artifact.width)
            .put("height", artifact.height)
            .put("duration_ms", artifact.durationMillis)
            .put("created_at", artifact.createdAtEpochMs)
            .put("qa_checks", JSONArray(artifact.qaChecks))
            .toString()
        val encrypted = protector.encrypt(json.toByteArray(Charsets.UTF_8))
        require(encrypted.size in 1..MAX_METADATA_BYTES) { "Final export metadata is empty or oversized." }
        val receiptName = "${timelineSha256.lowercase()}-${previewSha256.lowercase()}.dscp"
        atomicWrite(File(finalReceiptsDirectory(projectId), receiptName), encrypted)
        return artifact
    }

    @Synchronized
    fun loadFinal(
        projectId: String,
        expectedTimelineSha256: String,
        expectedPreviewSha256: String
    ): CreatorFinalExportArtifact? {
        require(expectedTimelineSha256.matches(SHA256_PATTERN) && expectedPreviewSha256.matches(SHA256_PATTERN)) {
            "Expected final export checksums are malformed."
        }
        val receiptName = "${expectedTimelineSha256.lowercase()}-${expectedPreviewSha256.lowercase()}.dscp"
        val manifest = File(finalReceiptsDirectory(projectId), receiptName)
        if (!manifest.isFile) return null
        require(manifest.length() in 1..MAX_METADATA_BYTES.toLong()) {
            "Final export metadata is empty or oversized."
        }
        val json = JSONObject(String(protector.decrypt(manifest.readBytes()), Charsets.UTF_8))
        require(json.getInt("schema_version") == FINAL_SCHEMA_VERSION && json.getString("project_id") == projectId) {
            "Final export metadata does not belong to this project."
        }
        val timelineHash = json.getString("timeline_sha256")
        val previewHash = json.getString("preview_sha256")
        require(timelineHash.equals(expectedTimelineSha256, true) && previewHash.equals(expectedPreviewSha256, true)) {
            "Final export metadata is not bound to the current timeline and approved preview."
        }
        val finalFile = File(json.getString("final_path")).canonicalFile
        requireInside(renderDirectory(projectId), finalFile)
        require(finalFile.isFile && finalFile.canRead() && finalFile.length() > MIN_PREVIEW_BYTES) {
            "Saved final MP4 is missing or incomplete."
        }
        val digest = json.getString("final_sha256")
        require(digest.matches(SHA256_PATTERN) && sha256(finalFile).equals(digest, true)) {
            "Saved final MP4 failed its SHA-256 check."
        }
        val facts = mediaProbe.inspect(finalFile)
        val width = json.getInt("width")
        val height = json.getInt("height")
        val duration = json.getLong("duration_ms")
        require(
            facts.width == width && facts.height == height && facts.durationMillis == duration &&
                facts.videoMime in setOf("video/avc", "video/h264") &&
                facts.audioMime == "audio/mp4a-latm" &&
                facts.audioSampleRate == 48_000 && facts.audioChannelCount == 2 &&
                maxOf(width, height) <= 2_560 && minOf(width, height) <= 1_440
        ) { "Saved final MP4 failed media-probe verification." }
        val checks = json.optJSONArray("qa_checks") ?: JSONArray()
        require(checks.length() > 0) { "Saved final export has no independent QA checks." }
        return CreatorFinalExportArtifact(
            projectId = projectId,
            timelineSha256 = timelineHash,
            previewSha256 = previewHash,
            file = finalFile,
            sha256 = digest,
            width = width,
            height = height,
            durationMillis = duration,
            qaChecks = (0 until checks.length()).map { checks.getString(it).take(500) },
            createdAtEpochMs = json.getLong("created_at")
        )
    }

    @Synchronized
    fun listFinalExports(projectId: String): List<CreatorFinalExportArtifact> {
        val directory = finalReceiptsDirectory(projectId)
        return directory.listFiles { file -> file.isFile && file.extension == "dscp" }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    val json = JSONObject(String(protector.decrypt(file.readBytes()), Charsets.UTF_8))
                    loadFinal(
                        projectId,
                        json.getString("timeline_sha256"),
                        json.getString("preview_sha256")
                    )
                }.getOrNull()
            }
            .distinctBy { it.sha256 }
            .sortedByDescending { it.createdAtEpochMs }
    }

    private fun previewsDirectory(projectId: String): File {
        require(projectId.matches(PROJECT_ID_PATTERN)) { "Creator project ID is invalid." }
        val projectDirectory = File(root, projectId).canonicalFile
        val directory = File(projectDirectory, "previews").canonicalFile
        ensureDirectory(directory)
        require(directory.parentFile == projectDirectory) {
            "Preview directory escapes the project store."
        }
        return directory
    }

    private fun renderDirectory(projectId: String): File {
        require(projectId.matches(PROJECT_ID_PATTERN)) { "Creator project ID is invalid." }
        val projectDirectory = File(projectsRoot, projectId).canonicalFile
        val directory = File(projectDirectory, "render").canonicalFile
        ensureDirectory(directory)
        require(directory.parentFile == projectDirectory) { "Final render directory escapes the project store." }
        return directory
    }

    private fun finalReceiptsDirectory(projectId: String): File {
        val projectDirectory = File(root, projectId).canonicalFile
        val directory = File(projectDirectory, "final-exports").canonicalFile
        ensureDirectory(directory)
        require(directory.parentFile == projectDirectory) { "Final export metadata directory escapes the project store." }
        return directory
    }

    private fun requireInside(directory: File, file: File) {
        val canonicalFile = file.canonicalFile
        require(canonicalFile.parentFile == directory.canonicalFile &&
            canonicalFile.extension.equals("mp4", ignoreCase = true)
        ) { "Preview file is outside the project preview directory." }
    }

    private fun atomicWrite(destination: File, bytes: ByteArray) {
        val temp = File.createTempFile(".preview-metadata-", ".part", destination.parentFile)
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.fd.sync()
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

    private fun ensureDirectory(directory: File) {
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create private preview metadata storage.")
        require(directory.isDirectory && directory.canRead() && directory.canWrite()) {
            "Private preview metadata storage is not accessible."
        }
    }

    private fun sha256(file: File): String =
        file.inputStream().buffered().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val FINAL_SCHEMA_VERSION = 1
        const val MANIFEST_FILE = "preview-manifest.dscp"
        const val MAX_METADATA_BYTES = 32 * 1024
        const val MAX_WARNINGS = 64
        const val MAX_QA_CHECKS = 64
        const val MIN_PREVIEW_BYTES = 1_024L
        val PROJECT_ID_PATTERN = Regex("[A-Za-z0-9._-]{4,64}")
        val SHA256_PATTERN = Regex("[a-fA-F0-9]{64}")
    }
}
