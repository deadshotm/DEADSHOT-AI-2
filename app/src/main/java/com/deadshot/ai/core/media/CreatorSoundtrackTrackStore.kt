package com.deadshot.ai.core.media

import com.deadshot.ai.core.workflow.CreatorProjectDataProtector
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Music/ambience/SFX track choices are persisted separately from narration manifests.
 * Only immutable trusted-asset IDs and bounded mix parameters are stored; no model-supplied
 * filesystem path is accepted. The record is AES-GCM protected by the Creator project key.
 */
enum class CreatorSoundtrackRole {
    MUSIC, AMBIENCE, SOUND_EFFECT;

    fun toAudioRole(): CreatorAudioRole = when (this) {
        MUSIC -> CreatorAudioRole.MUSIC
        AMBIENCE -> CreatorAudioRole.AMBIENCE
        SOUND_EFFECT -> CreatorAudioRole.SOUND_EFFECT
    }
}

data class CreatorSoundtrackAssignment(
    val assetId: String,
    val role: CreatorSoundtrackRole,
    /** Offset and fades use milliseconds; conversion to 48 kHz frames happens at export. */
    val startMillis: Long = 0L,
    val gain: Float = 1f,
    val fadeInMillis: Long = 0L,
    val fadeOutMillis: Long = 0L
)

class CreatorSoundtrackTrackStore(
    privateProjectsDirectory: File,
    private val protector: CreatorProjectDataProtector
) {
    private val root = File(privateProjectsDirectory, "soundtrack-tracks")

    @Synchronized
    fun save(projectId: String, assignments: List<CreatorSoundtrackAssignment>) {
        validateProjectId(projectId)
        validateAssignments(assignments)
        val file = trackFile(projectId)
        if (assignments.isEmpty()) {
            if (file.exists() && !file.delete()) {
                throw IOException("Could not remove the saved soundtrack assignment.")
            }
            return
        }
        val items = JSONArray()
        assignments.forEach { item ->
            items.put(
                JSONObject()
                    .put("asset_id", item.assetId)
                    .put("role", item.role.name)
                    .put("start_ms", item.startMillis)
                    .put("gain", item.gain.toDouble())
                    .put("fade_in_ms", item.fadeInMillis)
                    .put("fade_out_ms", item.fadeOutMillis)
            )
        }
        val plaintext = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("project_id", projectId)
            .put("tracks", items)
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) {
            "Soundtrack assignment data exceeds the storage limit."
        }
        val encrypted = protector.encrypt(plaintext)
        require(encrypted.size in 1..MAX_CIPHERTEXT_BYTES) {
            "Encrypted soundtrack assignment data is empty or oversized."
        }
        atomicWrite(file, encrypted)
    }

    @Synchronized
    fun load(projectId: String): List<CreatorSoundtrackAssignment> {
        validateProjectId(projectId)
        val file = trackFile(projectId)
        if (!file.isFile) return emptyList()
        require(file.length() in 1..MAX_CIPHERTEXT_BYTES.toLong()) {
            "Saved soundtrack assignment is empty or oversized."
        }
        val plain = protector.decrypt(file.readBytes())
        require(plain.size in 1..MAX_PLAINTEXT_BYTES) {
            "Decrypted soundtrack assignment is empty or oversized."
        }
        val json = JSONObject(String(plain, Charsets.UTF_8))
        require(json.getInt("schema_version") == SCHEMA_VERSION &&
            json.getString("project_id") == projectId) {
            "Soundtrack assignment belongs to a different project or schema."
        }
        val array = json.getJSONArray("tracks")
        require(array.length() in 1..MAX_TRACKS) {
            "Saved soundtrack assignment has an invalid track count."
        }
        val result = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            CreatorSoundtrackAssignment(
                assetId = item.getString("asset_id"),
                role = CreatorSoundtrackRole.valueOf(item.getString("role")),
                startMillis = item.getLong("start_ms"),
                gain = item.getDouble("gain").toFloat(),
                fadeInMillis = item.getLong("fade_in_ms"),
                fadeOutMillis = item.getLong("fade_out_ms")
            )
        }
        validateAssignments(result)
        return result
    }

    @Synchronized
    fun delete(projectId: String): Boolean {
        validateProjectId(projectId)
        val file = trackFile(projectId)
        if (!file.exists()) return false
        if (!file.delete()) throw IOException("Could not delete soundtrack assignments.")
        return true
    }

    private fun validateAssignments(assignments: List<CreatorSoundtrackAssignment>) {
        require(assignments.size <= MAX_TRACKS) {
            "A project may contain at most $MAX_TRACKS soundtrack tracks."
        }
        val ids = assignments.map { it.assetId }
        require(ids.distinct().size == ids.size) {
            "A soundtrack asset may be assigned only once; remove the old assignment before changing it."
        }
        assignments.forEach { item ->
            require(ASSET_ID.matches(item.assetId)) { "Soundtrack asset ID is invalid." }
            require(item.startMillis in 0L..MAX_TIMELINE_MILLIS) {
                "Soundtrack start offset must be between 0 and 24 hours."
            }
            require(item.gain.isFinite() && item.gain in 0f..4f) {
                "Soundtrack gain must be a finite value between 0 and 4."
            }
            require(item.fadeInMillis in 0L..MAX_FADE_MILLIS &&
                item.fadeOutMillis in 0L..MAX_FADE_MILLIS) {
                "Soundtrack fade durations must be between 0 and 6 hours."
            }
        }
    }

    private fun trackFile(projectId: String): File {
        val projectDirectory = File(root, projectId).canonicalFile
        val rootCanonical = root.canonicalFile
        require(projectDirectory.parentFile == rootCanonical) {
            "Soundtrack project path escaped private storage."
        }
        if (!projectDirectory.exists() && !projectDirectory.mkdirs()) {
            throw IOException("Could not create private soundtrack storage.")
        }
        require(projectDirectory.isDirectory) { "Soundtrack storage path is not a directory." }
        return File(projectDirectory, TRACK_FILE)
    }

    private fun atomicWrite(destination: File, bytes: ByteArray) {
        val parent = destination.parentFile ?: throw IOException("Invalid soundtrack storage path.")
        val temp = File.createTempFile(".soundtrack-", ".tmp", parent)
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(temp.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(temp.toPath(), destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun validateProjectId(projectId: String) {
        require(PROJECT_ID.matches(projectId)) { "Creator project ID is invalid." }
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val TRACK_FILE = "tracks.dsst"
        const val MAX_TRACKS = 32
        const val MAX_PLAINTEXT_BYTES = 32 * 1024
        const val MAX_CIPHERTEXT_BYTES = 33 * 1024
        const val MAX_TIMELINE_MILLIS = 24L * 60L * 60L * 1_000L
        const val MAX_FADE_MILLIS = 6L * 60L * 60L * 1_000L
        val PROJECT_ID = Regex("^[A-Za-z0-9._-]{4,64}$")
        val ASSET_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
