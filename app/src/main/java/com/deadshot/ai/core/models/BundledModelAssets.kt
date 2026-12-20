package com.deadshot.ai.core.models

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

data class BundledModelInfo(
    val id: String,
    val name: String,
    val role: String,
    val license: String,
    val modelAsset: String,
    val projectorAsset: String?,
    val modalities: List<String>,
    val languages: List<String>,
    val supportNote: String,
    val runtimeStatus: String
)

data class MaterializedModelFiles(
    val info: BundledModelInfo,
    val modelFile: File,
    val projectorFile: File?
)

/**
 * Verifies and materializes the model files embedded in the APK.
 * Only the selected model is copied into app-private storage.
 */
class BundledModelAssets(context: Context) {
    private val appContext = context.applicationContext
    private val assetRoot = "models"
    private val installRoot = File(appContext.filesDir, "models").apply {
        if (!exists() && !mkdirs()) throw IOException("Could not create private model storage.")
    }

    val isBundled: Boolean
        get() = readManifest() != null

    fun models(): List<BundledModelInfo> {
        val manifest = readManifest() ?: return emptyList()
        val array = manifest.optJSONArray("models") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                add(
                    BundledModelInfo(
                        id = id,
                        name = item.optString("name", id),
                        role = item.optString("role"),
                        license = item.optString("license"),
                        modelAsset = item.optString("model_asset"),
                        projectorAsset = item.optString("projector_asset").takeIf { it.isNotBlank() },
                        modalities = item.optJSONArray("modalities").toStringList(),
                        languages = item.optJSONArray("text_languages").toStringList(),
                        supportNote = item.optString("bengali_support", item.optString("language_note")),
                        runtimeStatus = item.optString("runtime_status", "RUNTIME_STATUS_UNKNOWN")
                    )
                )
            }
        }
    }

    fun modelInfo(id: String): BundledModelInfo? = models().firstOrNull { it.id == id }

    /**
     * Copies and verifies every payload required by a model before returning
     * filesystem paths. LFM3's projector is mandatory and copied with its model.
     */
    suspend fun materializeModel(id: String): MaterializedModelFiles = withContext(Dispatchers.IO) {
        val info = modelInfo(id) ?: throw IOException("Model '" + id + "' is not listed in the APK manifest.")
        val requiredPaths = buildList {
            add(info.modelAsset)
            info.projectorAsset?.let(::add)
        }
        val manifest = readManifest()
            ?: throw IOException("Bundled model manifest is missing from this APK.")
        val records = manifest.optJSONArray("files")
            ?: throw IOException("Bundled model manifest has no file index.")

        val requiredBytes = requiredPaths.sumOf { path ->
            (0 until records.length()).asSequence()
                .mapNotNull { records.optJSONObject(it) }
                .firstOrNull { it.optString("path") == path }
                ?.optLong("size_bytes", -1L)
                ?.takeIf { it >= 0L }
                ?: throw IOException("Required model asset '" + path + "' is missing from the manifest.")
        }
        val availableBytes = StatFs(installRoot.absolutePath).availableBytes
        require(availableBytes - requiredBytes >= MINIMUM_FREE_SPACE_BYTES) {
            "Not enough free storage to extract " + info.name + ". Keep at least 1 GiB free after extraction."
        }

        val modelFile = materializeVerified(info.modelAsset, records)
        val projectorFile = info.projectorAsset?.let { materializeVerified(it, records) }
        validateGgufHeader(modelFile)
        if (projectorFile != null) validateGgufHeader(projectorFile)
        MaterializedModelFiles(info, modelFile, projectorFile)
    }

    fun bundledSizeBytes(): Long =
        readManifest()?.optLong("total_size_bytes", 0L) ?: 0L

    private fun materializeVerified(path: String, records: org.json.JSONArray): File {
        requireSafeRelativePath(path)
        var expectedSize = -1L
        var expectedSha = ""
        for (index in 0 until records.length()) {
            val record = records.optJSONObject(index) ?: continue
            if (record.optString("path") == path) {
                expectedSize = record.optLong("size_bytes", -1L)
                expectedSha = record.optString("sha256")
                break
            }
        }
        require(expectedSize >= 4L && expectedSha.matches(Regex("[0-9a-fA-F]{64}"))) {
            "Model asset '" + path + "' has no valid size or checksum in the APK manifest."
        }

        val destination = File(installRoot, path)
        if (destination.isFile && destination.length() == expectedSize &&
            sha256(destination).equals(expectedSha, ignoreCase = true)
        ) {
            return destination
        }

        val parent = destination.parentFile ?: throw IOException("Invalid model asset destination.")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create model asset directory.")
        val temporary = File(parent, destination.name + ".part")
        temporary.delete()

        appContext.assets.open(assetRoot + "/" + path).buffered().use { input ->
            temporary.outputStream().buffered().use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > expectedSize) throw IOException("Model asset exceeded its manifested size.")
                    output.write(buffer, 0, read)
                }
                output.flush()
                if (total != expectedSize) throw IOException("Model asset size did not match the manifest.")
            }
        }

        if (!sha256(temporary).equals(expectedSha, ignoreCase = true)) {
            temporary.delete()
            throw IOException("Model asset SHA-256 did not match the APK manifest.")
        }
        if (destination.exists() && !destination.delete()) {
            temporary.delete()
            throw IOException("Could not replace the previous model asset.")
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IOException("Could not atomically install the verified model asset.")
        }
        return destination
    }

    private fun readManifest(): JSONObject? = runCatching {
        appContext.assets.open(assetRoot + "/asset-manifest.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
    }.getOrNull()

    private fun requireSafeRelativePath(path: String) {
        require(path.isNotBlank() && !path.startsWith("/") &&
            path.split('/').none { it.isBlank() || it == "." || it == ".." } &&
            !path.contains('\\')
        ) { "Unsafe model asset path." }
    }

    private fun validateGgufHeader(file: File) {
        val magic = ByteArray(4)
        FileInputStream(file).use { input ->
            require(input.read(magic) == 4 && String(magic, Charsets.US_ASCII) == "GGUF") {
                "Model file " + file.name + " is not a valid GGUF file."
            }
        }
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

    private fun org.json.JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) {
                val value = optString(index)
                if (value.isNotBlank()) add(value)
            }
        }
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 1024 * 1024
        private const val MINIMUM_FREE_SPACE_BYTES = 1024L * 1024L * 1024L
    }
}
