package com.deadshot.ai.core.media

import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Encrypted, project-scoped receipt for the preview explicitly approved by the owner. */
class CreatorPreviewApprovalStore(
    privateProjectsDirectory: File,
    private val protector: CreatorProjectDataProtector
) {
    private val root = File(privateProjectsDirectory, "preview-approvals")

    init { ensureDirectory(root) }

    @Synchronized
    fun save(approval: CreatorPreviewApproval): CreatorPreviewApproval {
        require(approval.ownerConfirmed) { "Only an owner-confirmed preview may be persisted." }
        val directory = projectDirectory(approval.projectId)
        requireInside(directory, approval.previewFile)
        require(approval.previewFile.isFile && approval.previewFile.canRead()) {
            "Approved preview file is missing or unreadable."
        }
        require(sha256(approval.previewFile).equals(approval.previewSha256, ignoreCase = true)) {
            "Approved preview checksum does not match the file."
        }
        val json = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("project_id", approval.projectId)
            .put("timeline_sha256", approval.timelineSha256)
            .put("preview_path", approval.previewFile.canonicalPath)
            .put("preview_sha256", approval.previewSha256)
            .put("owner_confirmed", true)
            .put("approved_at", approval.approvedAtEpochMs)
            .toString()
        val encrypted = protector.encrypt(json.toByteArray(Charsets.UTF_8))
        require(encrypted.size <= MAX_CIPHERTEXT_BYTES) { "Preview approval receipt is oversized." }
        atomicWrite(File(directory, APPROVAL_FILE), encrypted)
        return approval.copy(previewFile = approval.previewFile.canonicalFile)
    }

    @Synchronized
    fun load(projectId: String): CreatorPreviewApproval? {
        val file = File(projectDirectory(projectId), APPROVAL_FILE)
        if (!file.isFile) return null
        require(file.length() in 1..MAX_CIPHERTEXT_BYTES.toLong()) {
            "Preview approval receipt is empty or oversized."
        }
        val json = JSONObject(String(protector.decrypt(file.readBytes()), Charsets.UTF_8))
        require(json.getInt("schema_version") == SCHEMA_VERSION &&
            json.getString("project_id") == projectId && json.getBoolean("owner_confirmed")) {
            "Preview approval receipt is invalid."
        }
        val preview = File(json.getString("preview_path")).canonicalFile
        requireInside(projectDirectory(projectId), preview)
        require(preview.isFile && preview.canRead()) { "Approved preview is missing." }
        val expectedHash = json.getString("preview_sha256")
        require(sha256(preview).equals(expectedHash, ignoreCase = true)) {
            "Approved preview has changed since owner approval."
        }
        return CreatorPreviewApproval(
            projectId = projectId,
            timelineSha256 = json.getString("timeline_sha256"),
            previewFile = preview,
            previewSha256 = expectedHash,
            ownerConfirmed = true,
            approvedAtEpochMs = json.getLong("approved_at")
        )
    }

    @Synchronized
    fun revoke(projectId: String): Boolean {
        val file = File(projectDirectory(projectId), APPROVAL_FILE)
        if (!file.exists()) return false
        if (!file.delete()) throw IOException("Could not revoke the preview approval receipt.")
        return true
    }

    private fun projectDirectory(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9._-]{4,64}"))) { "Creator project ID is invalid." }
        return File(root, id).canonicalFile.also(::ensureDirectory)
    }

    private fun requireInside(directory: File, file: File) {
        val base = directory.canonicalPath + File.separator
        require(file.canonicalPath.startsWith(base)) {
            "Preview approval file must remain inside this project's private preview directory."
        }
    }

    private fun ensureDirectory(directory: File) {
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create preview approval storage.")
        if (!directory.isDirectory) throw IOException("Preview approval storage path is not a directory.")
    }

    private fun atomicWrite(destination: File, bytes: ByteArray) {
        val parent = destination.parentFile ?: throw IOException("Invalid preview approval path.")
        ensureDirectory(parent)
        val temp = File.createTempFile(".${destination.name}.", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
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

    private fun sha256(file: File): String =
        FileInputStream(file).use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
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
        const val APPROVAL_FILE = "approval.dscp"
        const val MAX_CIPHERTEXT_BYTES = 4_096
    }
}
