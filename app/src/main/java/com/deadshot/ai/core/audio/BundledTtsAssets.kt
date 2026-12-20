package com.deadshot.ai.core.audio

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

data class BundledTtsModelInfo(
    val id: String,
    val name: String,
    val languages: List<String>,
    val license: String,
    val voices: List<String>,
    val modelAsset: String,
    val runtimeStatus: String
)

/**
 * Reads the signed APK's TTS manifest and installs only indexed assets into
 * app-private storage after checking exact size and SHA-256.
 *
 * Bundled weights are not considered an active speech engine until a native
 * Android frontend and inference adapter pass their own runtime checks.
 */
class BundledTtsAssets(context: Context) {
    private val appContext = context.applicationContext
    private val assetRoot = "tts"
    private val installRoot = File(appContext.filesDir, "tts-models").apply {
        if (!exists() && !mkdirs()) throw IOException("Could not create private TTS model storage.")
    }

    val isBundled: Boolean
        get() = readManifest() != null

    fun models(): List<BundledTtsModelInfo> {
        val manifest = readManifest() ?: return emptyList()
        val modelArray = manifest.optJSONArray("models") ?: return emptyList()
        val runtimeStatus = manifest.optJSONObject("runtime_status") ?: JSONObject()
        return buildList {
            for (index in 0 until modelArray.length()) {
                val item = modelArray.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                add(
                    BundledTtsModelInfo(
                        id = id,
                        name = item.optString("name", id),
                        languages = item.optJSONArray("language").toStringList(),
                        license = item.optString("license"),
                        voices = item.optJSONArray("voices").toStringList(),
                        modelAsset = item.optString("model_asset"),
                        runtimeStatus = runtimeStatus.optString(
                            id.replace('-', '_'),
                            "RUNTIME_STATUS_UNKNOWN"
                        )
                    )
                )
            }
        }
    }

    fun bundledSizeBytes(): Long =
        readManifest()?.optLong("total_size_bytes", 0L) ?: 0L

    /**
     * Copies one indexed APK asset to app-private storage and verifies its
     * exact length and SHA-256. The caller decides whether it has a compatible
     * native inference adapter for the selected file.
     */
    private val installMutex = Mutex()

    suspend fun materializeVerified(relativeAssetPath: String): File = installMutex.withLock {
        withContext(Dispatchers.IO) {
        requireSafeRelativePath(relativeAssetPath)
        val manifest = readManifest()
            ?: throw IOException("Bundled TTS manifest is missing from this APK.")
        val records = manifest.optJSONArray("files")
            ?: throw IOException("Bundled TTS manifest has no file index.")

        val entry = findRecord(records, relativeAssetPath)
            ?: throw IOException("Requested TTS asset is not present in the signed APK manifest.")
        val expectedSize = entry.optLong("size_bytes", -1L)
        val expectedSha = entry.optString("sha256")
        require(expectedSize >= 0L && expectedSha.matches(Regex("[0-9a-fA-F]{64}"))) {
            "TTS asset is missing a valid size or SHA-256 entry."
        }

        val destination = File(installRoot, relativeAssetPath)
        if (destination.isFile && destination.length() == expectedSize &&
            sha256(destination).equals(expectedSha, ignoreCase = true)
        ) {
            return@withContext destination
        }

        val parent = destination.parentFile ?: throw IOException("Invalid TTS asset destination.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create TTS asset directory.")
        }
        // A unique sibling prevents collisions with stale files or other
        // callers. The mutex serializes destination replacement for this store.
        val temporary = File.createTempFile(".${destination.name}.", ".part", parent)
        try {
            appContext.assets.open("$assetRoot/$relativeAssetPath").buffered().use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > expectedSize) {
                            throw IOException("TTS asset exceeded its manifested size.")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                    if (copied != expectedSize) {
                        throw IOException("TTS asset size did not match the APK manifest.")
                    }
                }
            }

            if (!sha256(temporary).equals(expectedSha, ignoreCase = true)) {
                throw IOException("TTS asset SHA-256 did not match the APK manifest.")
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace the previous TTS asset.")
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("Could not atomically install the verified TTS asset.")
            }
            destination
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        }
    }

    private fun findRecord(records: JSONArray, path: String): JSONObject? {
        for (index in 0 until records.length()) {
            val record = records.optJSONObject(index) ?: continue
            if (record.optString("path") == path) return record
        }
        return null
    }

    private fun readManifest(): JSONObject? = runCatching {
        appContext.assets.open("$assetRoot/asset-manifest.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
    }.getOrNull()

    private fun requireSafeRelativePath(path: String) {
        require(
            path.isNotBlank() &&
                !path.startsWith("/") &&
                !path.contains('\\') &&
                path.split('/').none { it.isBlank() || it == "." || it == ".." }
        ) { "Unsafe TTS asset path." }
    }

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

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                val value = optString(index)
                if (value.isNotBlank()) add(value)
            }
        }
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 128 * 1024
    }
}
