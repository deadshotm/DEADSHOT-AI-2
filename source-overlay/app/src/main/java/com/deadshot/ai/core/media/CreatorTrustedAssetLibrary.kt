package com.deadshot.ai.core.media

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Properties

enum class CreatorAssetRights { UNREVIEWED, CLEARED_FOR_COMMERCIAL_USE, REJECTED }

data class CreatorTrustedAssetRecord(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sha256: String,
    val byteCount: Long,
    val sourceReference: String,
    val rights: CreatorAssetRights,
    val licenseEvidence: String?
)

/**
 * App-private, bounded import and integrity-checked asset registry.
 * Model output can request an ID, but cannot supply a filesystem path or self-clear rights.
 */
class CreatorTrustedAssetLibrary(
    private val root: File,
    private val maxAssetBytes: Long = 512L * 1024L * 1024L
) {
    init { require(maxAssetBytes > 0L) }

    @Synchronized
    fun importAsset(
        source: File,
        id: String,
        sourceReference: String,
        rights: CreatorAssetRights = CreatorAssetRights.UNREVIEWED,
        licenseEvidence: String? = null
    ): CreatorTrustedAssetRecord {
        require(ID.matches(id)) { "Asset ID must be a safe 1-64 character identifier." }
        require(sourceReference.isNotBlank()) { "Asset provenance reference is required." }
        require(source.isFile && source.canRead()) { "Source asset is not a readable file." }
        require(source.length() in 1..maxAssetBytes) { "Asset is empty or exceeds the configured import limit." }
        if (rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE) {
            require(!licenseEvidence.isNullOrBlank()) { "Commercial clearance requires recorded license evidence." }
        }
        val mime = detectMime(source)
        require(mime != null) { "Unsupported asset type. Allowed: JPEG, PNG, WebP, MP4, WebM and WAV." }
        val directory = File(root, id)
        require(!directory.exists()) { "Asset ID already exists; import with a new ID to preserve originals." }
        require(directory.mkdirs()) { "Could not create private asset directory." }
        val target = File(directory, "asset.bin")
        val temp = File(directory, "asset.part")
        try {
            FileInputStream(source).use { input -> FileOutputStream(temp).use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= maxAssetBytes) { "Asset exceeded the import size limit while copying." }
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            } }
            val hash = sha256(temp)
            require(temp.renameTo(target)) { "Could not atomically finalize imported asset." }
            val record = CreatorTrustedAssetRecord(id, target.name, mime, hash, target.length(), sourceReference.trim(), rights, licenseEvidence?.trim())
            writeManifest(directory, record)
            return record
        } catch (error: Exception) {
            temp.delete(); target.delete(); directory.deleteRecursively()
            throw error
        }
    }

    @Synchronized
    fun resolve(id: String): File {
        require(ID.matches(id)) { "Invalid asset ID." }
        val directory = File(root, id).canonicalFile
        require(directory.parentFile == root.canonicalFile) { "Asset path escaped the private library." }
        val record = readManifest(directory)
        val file = File(directory, record.fileName).canonicalFile
        require(file.parentFile == directory && file.isFile && file.length() == record.byteCount) {
            "Asset file is missing or its size changed."
        }
        require(sha256(file) == record.sha256) { "Asset checksum mismatch; refusing to use modified media." }
        return file
    }

    /** Lists only manifests that can be parsed; callers still resolve/hash-check before use. */
    @Synchronized
    fun listRecords(): List<CreatorTrustedAssetRecord> {
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty()
            .filter { it.isDirectory && ID.matches(it.name) }
            .sortedBy { it.name }
            .mapNotNull { directory -> runCatching { readManifest(directory) }.getOrNull() }
    }

    @Synchronized
    fun record(id: String): CreatorTrustedAssetRecord {
        require(ID.matches(id))
        val directory = File(root, id).canonicalFile
        require(directory.parentFile == root.canonicalFile)
        return readManifest(directory)
    }

    /** Only integrity-valid assets with explicit license evidence enter the final-export trust set. */
    @Synchronized
    fun commerciallyClearedAssetIds(): Set<String> {
        if (!root.isDirectory) return emptySet()
        return root.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }.mapNotNull { directory ->
            try {
                val record = readManifest(directory)
                if (record.rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE &&
                    !record.licenseEvidence.isNullOrBlank() && resolve(record.id).isFile
                ) record.id else null
            } catch (_: Exception) { null }
        }.toSet()
    }
    @Synchronized
    fun setRights(id: String, rights: CreatorAssetRights, licenseEvidence: String? = null): CreatorTrustedAssetRecord {
        val current = record(id)
        if (rights == CreatorAssetRights.CLEARED_FOR_COMMERCIAL_USE) {
            require(!licenseEvidence.isNullOrBlank()) { "Commercial clearance requires recorded license evidence." }
        }
        val updated = current.copy(rights = rights, licenseEvidence = licenseEvidence?.trim())
        writeManifest(File(root, id), updated)
        return updated
    }

    private fun writeManifest(directory: File, record: CreatorTrustedAssetRecord) {
        val props = Properties().apply {
            setProperty("id", record.id); setProperty("fileName", record.fileName)
            setProperty("mimeType", record.mimeType); setProperty("sha256", record.sha256)
            setProperty("byteCount", record.byteCount.toString()); setProperty("sourceReference", record.sourceReference)
            setProperty("rights", record.rights.name); setProperty("licenseEvidence", record.licenseEvidence.orEmpty())
        }
        val temp = File(directory, "manifest.part")
        FileOutputStream(temp).use { props.store(it, "DEADSHOT trusted asset record"); it.fd.sync() }
        val manifest = File(directory, "manifest.properties")
        if (!temp.renameTo(manifest)) { temp.delete(); throw IllegalStateException("Could not commit asset manifest.") }
    }

    private fun readManifest(directory: File): CreatorTrustedAssetRecord {
        val manifest = File(directory, "manifest.properties")
        require(manifest.isFile) { "Asset record does not exist." }
        val props = Properties().apply { FileInputStream(manifest).use { load(it) } }
        return CreatorTrustedAssetRecord(
            props.getProperty("id") ?: error("Asset ID missing."),
            props.getProperty("fileName") ?: error("Asset filename missing."),
            props.getProperty("mimeType") ?: error("Asset MIME type missing."),
            props.getProperty("sha256") ?: error("Asset hash missing."),
            props.getProperty("byteCount")?.toLongOrNull() ?: error("Asset size invalid."),
            props.getProperty("sourceReference") ?: error("Asset provenance missing."),
            CreatorAssetRights.valueOf(props.getProperty("rights") ?: error("Asset rights missing.")),
            props.getProperty("licenseEvidence")?.ifBlank { null }
        )
    }

    private fun detectMime(file: File): String? = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "wav" -> "audio/wav"
        else -> null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object { val ID = Regex("^[A-Za-z0-9_-]{1,64}$") }
}
