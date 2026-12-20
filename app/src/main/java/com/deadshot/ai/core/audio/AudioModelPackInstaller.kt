package com.deadshot.ai.core.audio

import android.content.Context
import android.os.StatFs
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.deadshot.ai.core.io.CancellableFileDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class AudioModelInstallProgress(
    val packId: String,
    val fileName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
)

data class InstalledEnvironmentalSoundModel(val modelFile: File, val labelsFile: File)
data class InstalledSileroVadModel(val modelFile: File)

data class InstalledWakeWordModel(
    val directory: File,
    val config: OnlineModelConfig,
    val keywordsFile: File,
)

/**
 * Installs bundled-first or owner-requested audio model packs into app-private storage.
 *
 * Bundled assets and resumable downloads are bounded by pinned byte counts,
 * SHA-256 verified, and promoted atomically only after all required files pass
 * validation. The installer never extracts arbitrary archive paths or links.
 */
class AudioModelPackInstaller(
    context: Context,
    private val onProgress: (AudioModelInstallProgress) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "audio-models")
    private val mutex = Mutex()

    init {
        if (!root.exists() && !root.mkdirs()) {
            throw IOException("Could not create private audio model storage.")
        }
    }

    suspend fun installWakeWordPack(): InstalledWakeWordModel = mutex.withLock {
        withContext(Dispatchers.IO) {
            val pack = AudioModelPackCatalog.wakeWord
            val archiveSpec = pack.assets.single()
            val expectedArchiveSha256 = requireNotNull(archiveSpec.sha256) {
                "Wake Word archive must have a pinned SHA-256 before installation."
            }
            val bundledFiles = requiredKwsFiles().filterNot { it == "keywords.txt" }
            val hasBundledPack = bundledFiles.all { name ->
                hasBundledAsset("audio/models/wake-word/deadshot-en/$name")
            }
            val archive = if (hasBundledPack) null else downloadVerified(pack.id, archiveSpec)
            val target = File(root, "wake-word/deadshot-en")
            val staging = File(root, "wake-word/.deadshot-en-staging")
            val backup = File(root, "wake-word/.deadshot-en-backup")
            staging.deleteRecursively()
            if (!staging.mkdirs()) throw IOException("Could not create Wake Word staging directory.")

            try {
                if (archive != null) {
                    extractVerifiedKwsArchive(archive, staging)
                } else {
                    bundledFiles.forEach { name ->
                        copyBundledAsset("audio/models/wake-word/deadshot-en/$name", File(staging, name))
                    }
                    verifyBundledWakeWordModelAssets(staging, bundledFiles, expectedArchiveSha256)
                }
                installBundledDeadshotKeywordFile(staging, expectedArchiveSha256)
                val required = requiredKwsFiles()
                required.forEach { name ->
                    val file = File(staging, name)
                    require(file.isFile && file.length() > 0L) {
                        "Wake Word archive is missing required model file: $name"
                    }
                }
                val manifestEntries = required.map { name ->
                    val file = File(staging, name)
                    "$name=${CancellableFileDigest.sha256(file)}"
                }
                val manifest = buildString {
                    appendLine("archive_sha256=$expectedArchiveSha256")
                    manifestEntries.forEach { appendLine(it) }
                }
                File(staging, VERIFIED_MARKER).writeText(manifest, Charsets.UTF_8)

                val parent = target.parentFile ?: throw IOException("Invalid Wake Word destination.")
                if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create Wake Word destination.")
                backup.deleteRecursively()
                if (target.exists() && !target.renameTo(backup)) {
                    throw IOException("Could not stage the previous Wake Word model.")
                }
                if (!staging.renameTo(target)) {
                    if (backup.exists()) backup.renameTo(target)
                    throw IOException("Could not atomically install the verified Wake Word model.")
                }
                backup.deleteRecursively()
                archive?.delete()
                installedWakeWordModel(target)
            } catch (error: Throwable) {
                staging.deleteRecursively()
                throw error
            }
        }
    }

    /**
     * Installs AudioSet INT8 after validating the model SHA-256 and the labels\n     * file against its immutable upstream Git blob identifier. The verified CSV\n     * SHA-256 is computed and stored for subsequent app-private integrity checks.
     */
    suspend fun installEnvironmentalSoundPack(): File = mutex.withLock {
        withContext(Dispatchers.IO) {
            val pack = AudioModelPackCatalog.environmentalSound
            require(pack.assets.isNotEmpty())
            require(pack.assets.all { !it.sha256.isNullOrBlank() || !it.gitBlobSha1.isNullOrBlank() }) {
                "Environmental Sound pack is blocked: every asset needs a pinned upstream SHA-256 or immutable Git blob identifier."
            }
            val staging = File(root, "environment/.staging")
            val target = File(root, "environment/audio-tagging")
            staging.deleteRecursively()
            if (!staging.mkdirs()) throw IOException("Could not create AudioTagging staging directory.")
            try {
                pack.assets.forEach { spec ->
                    val downloaded = downloadVerified(pack.id, spec)
                    downloaded.copyTo(File(staging, spec.fileName), overwrite = true)
                }
                val markerLines = mutableListOf<String>()
                pack.assets.forEach { spec ->
                    val file = File(staging, spec.fileName)
                    spec.sizeBytes?.let { require(file.length() == it) }
                    val sha256 = CancellableFileDigest.sha256(file)
                    spec.sha256?.let { require(sha256.equals(it, true)) }
                    spec.gitBlobSha1?.let {
                        require(gitBlobSha1(file).equals(it, true)) { "Git blob verification failed for ${spec.fileName}." }
                        markerLines += "${spec.fileName}.git_sha1=$it"
                    }
                    markerLines += "${spec.fileName}=$sha256"
                }
                File(staging, VERIFIED_MARKER).writeText(markerLines.joinToString("\n"), Charsets.UTF_8)
                val backup = File(root, "environment/.backup")
                backup.deleteRecursively()
                if (target.exists() && !target.renameTo(backup)) throw IOException("Could not replace old AudioTagging pack.")
                if (!staging.renameTo(target)) {
                    if (backup.exists()) backup.renameTo(target)
                    throw IOException("Could not activate verified AudioTagging pack.")
                }
                backup.deleteRecursively()
                File(target, "model.int8.onnx")
            } catch (error: Throwable) {
                staging.deleteRecursively()
                throw error
            }
        }
    }

    /** Install the small Sherpa Silero VAD v4 16 kHz model with pinned SHA-256 verification. */
    suspend fun installSileroVadPack(): InstalledSileroVadModel = mutex.withLock {
        withContext(Dispatchers.IO) {
            val spec = AudioModelPackCatalog.sileroVad.assets.single()
            val parent = File(root, "vad")
            val staging = File(parent, ".silero-v4-staging")
            val target = File(parent, "silero-v4-16khz")
            val backup = File(parent, ".silero-v4-backup")
            staging.deleteRecursively()
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException("Could not create private Silero VAD model directory.")
            }
            if (!staging.mkdirs()) throw IOException("Could not create Silero VAD staging directory.")
            try {
                val stagedModel = File(staging, spec.fileName)
                val bundledPath = "audio/models/vad/" + spec.fileName
                if (hasBundledAsset(bundledPath)) {
                    copyBundledAsset(bundledPath, stagedModel)
                } else {
                    downloadVerified(AudioModelPackCatalog.SILERO_VAD_ID, spec)
                        .copyTo(stagedModel, overwrite = true)
                }
                require(stagedModel.length() == spec.sizeBytes) {
                    "Silero VAD model size does not match the pinned release asset."
                }
                require(CancellableFileDigest.sha256(stagedModel).equals(spec.sha256, true)) {
                    "Silero VAD model SHA-256 verification failed."
                }
                File(staging, VERIFIED_MARKER).writeText(
                    "file=${spec.fileName}\nsize=${stagedModel.length()}\nsha256=${spec.sha256}\n",
                    Charsets.UTF_8,
                )

                backup.deleteRecursively()
                if (target.exists() && !target.renameTo(backup)) {
                    throw IOException("Could not stage the existing Silero VAD installation.")
                }
                if (!staging.renameTo(target)) {
                    if (backup.exists()) backup.renameTo(target)
                    throw IOException("Could not atomically install the verified Silero VAD model.")
                }
                backup.deleteRecursively()
                requireNotNull(installedSileroVadModelOrNull()) {
                    "Installed Silero VAD model failed its final integrity check."
                }
            } catch (error: Throwable) {
                staging.deleteRecursively()
                throw error
            }
        }
    }

    /** Return a model path only after rechecking its pinned release digest. */
    suspend fun installedSileroVadModelOrNull(): InstalledSileroVadModel? = withContext(Dispatchers.IO) {
        val spec = AudioModelPackCatalog.sileroVad.assets.single()
        val directory = File(root, "vad/silero-v4-16khz")
        val marker = File(directory, VERIFIED_MARKER)
        val model = File(directory, spec.fileName)
        if (!marker.isFile || !model.isFile) return@withContext null
        val values = marker.readLines(Charsets.UTF_8).mapNotNull { line ->
            val split = line.indexOf('=')
            if (split <= 0) null else line.substring(0, split) to line.substring(split + 1)
        }.toMap()
        if (values["file"] != spec.fileName ||
            values["size"]?.toLongOrNull() != spec.sizeBytes ||
            !values["sha256"].equals(spec.sha256, true) ||
            model.length() != spec.sizeBytes ||
            !CancellableFileDigest.sha256(model).equals(spec.sha256, true)
        ) return@withContext null
        InstalledSileroVadModel(model)
    }

    /** Apply the CI-generated DEADSHOT phrase to an already verified model pack without redownloading it. */
    suspend fun configureInstalledWakeWordPack(): InstalledWakeWordModel = mutex.withLock {
        withContext(Dispatchers.IO) {
            val directory = File(root, "wake-word/deadshot-en")
            require(isWakeWordModelPackInstalled()) {
                "A complete hash-verified Wake Word model pack must be installed before configuring the phrase."
            }
            val marker = File(directory, VERIFIED_MARKER)
            val currentLines = marker.readLines(Charsets.UTF_8)
            val currentValues = currentLines.mapNotNull { line ->
                val split = line.indexOf('=')
                if (split <= 0) null else line.substring(0, split) to line.substring(split + 1)
            }.toMap()
            val expectedArchiveSha = AudioModelPackCatalog.wakeWord.assets.single().sha256
            require(currentValues["archive_sha256"] == expectedArchiveSha) {
                "Installed Wake Word pack does not match the pinned archive."
            }

            installBundledDeadshotKeywordFile(directory, expectedArchiveSha)
            val keywordSha = CancellableFileDigest.sha256(File(directory, "keywords.txt"))
            val updatedLines = currentLines.filterNot { it.startsWith("keywords.txt=") } +
                "keywords.txt=$keywordSha"
            val temporaryMarker = File(directory, "$VERIFIED_MARKER.part")
            temporaryMarker.writeText(updatedLines.joinToString("\n") + "\n", Charsets.UTF_8)
            try {
                java.nio.file.Files.move(
                    temporaryMarker.toPath(),
                    marker.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (error: Throwable) {
                temporaryMarker.delete()
                throw IOException("Could not atomically update the verified Wake Word marker.", error)
            }
            require(isWakeWordInstalled()) {
                "The configured DEADSHOT wake phrase did not pass its final integrity check."
            }
            installedWakeWordModel(directory)
        }
    }

    /** True when the pinned model assets are installed and their file hashes still match. */
    suspend fun isWakeWordModelPackInstalled(): Boolean = withContext(Dispatchers.IO) {
        val directory = File(root, "wake-word/deadshot-en")
        val marker = File(directory, VERIFIED_MARKER)
        if (!marker.isFile) return@withContext false
        val values = marker.readLines(Charsets.UTF_8).mapNotNull { line ->
            val split = line.indexOf('=')
            if (split <= 0) null else line.substring(0, split) to line.substring(split + 1)
        }.toMap()
        val archiveHash = AudioModelPackCatalog.wakeWord.assets.single().sha256
        if (values["archive_sha256"] != archiveHash) return@withContext false
        for (name in requiredKwsFiles()) {
            val file = File(directory, name)
            val expected = values[name] ?: return@withContext false
            if (!file.isFile || file.length() <= 0L ||
                !CancellableFileDigest.sha256(file).equals(expected, true)
            ) return@withContext false
        }
        true
    }

    /**
     * A downloaded upstream sample keyword list is not proof that it listens for
     * "Deadshot". Only expose the KWS model to the service when the keyword file
     * contains the single BPE sequence generated for DEADSHOT and recorded in the CI provenance manifest.
     */
    suspend fun isWakeWordInstalled(): Boolean = withContext(Dispatchers.IO) {
        if (!isWakeWordModelPackInstalled()) return@withContext false
        val directory = File(root, "wake-word/deadshot-en")
        val keywords = File(directory, "keywords.txt")
        val tokens = File(directory, "tokens.txt")
        if (!keywords.isFile || !tokens.isFile) return@withContext false
        DeadshotWakeWordKeywordValidator.isValidBpeKeywordFile(
            keywordText = keywords.readText(Charsets.UTF_8),
            tokenText = tokens.readText(Charsets.UTF_8),
        )
    }

    suspend fun installedWakeWordModelOrNull(): InstalledWakeWordModel? = withContext(Dispatchers.IO) {
        val directory = File(root, "wake-word/deadshot-en")
        if (!isWakeWordInstalled()) return@withContext null
        installedWakeWordModel(directory)
    }

    suspend fun installedEnvironmentalSoundModelOrNull(): InstalledEnvironmentalSoundModel? = withContext(Dispatchers.IO) {
        val directory = File(root, "environment/audio-tagging")
        val marker = File(directory, VERIFIED_MARKER)
        if (!marker.isFile) return@withContext null
        val values = marker.readLines(Charsets.UTF_8).mapNotNull { line ->
            val split = line.indexOf('=')
            if (split <= 0) null else line.substring(0, split) to line.substring(split + 1)
        }.toMap()
        for (spec in AudioModelPackCatalog.environmentalSound.assets) {
            val file = File(directory, spec.fileName)
            val storedSha256 = values[spec.fileName] ?: return@withContext null
            if (!file.isFile || (spec.sizeBytes != null && file.length() != spec.sizeBytes) ||
                !CancellableFileDigest.sha256(file).equals(storedSha256, true)
            ) return@withContext null
            spec.sha256?.let { if (!storedSha256.equals(it, true)) return@withContext null }
            spec.gitBlobSha1?.let {
                if (values["${spec.fileName}.git_sha1"] != it || !gitBlobSha1(file).equals(it, true)) {
                    return@withContext null
                }
            }
        }
        InstalledEnvironmentalSoundModel(
            modelFile = File(directory, "model.int8.onnx"),
            labelsFile = File(directory, "class_labels_indices.csv"),
        )
    }

    private suspend fun installBundledDeadshotKeywordFile(directory: File, expectedArchiveSha256: String?) {
        require(!expectedArchiveSha256.isNullOrBlank()) {
            "Pinned KWS archive hash is required before installing the Deadshot keyword file."
        }
        val manifestText = appContext.assets.open("audio/deadshot-keywords-manifest.json")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val manifest = org.json.JSONObject(manifestText)
        require(manifest.optInt("schema_version") == 1 &&
            manifest.optString("phrase") == "DEADSHOT" &&
            manifest.optString("tokens_type") == "bpe" &&
            manifest.optString("model_archive_sha256").equals(expectedArchiveSha256, true)
        ) {
            "Bundled Deadshot keyword manifest does not match the pinned KWS model."
        }

        val tokenFile = File(directory, "tokens.txt")
        require(tokenFile.isFile && CancellableFileDigest.sha256(tokenFile)
            .equals(manifest.optString("tokens_sha256"), true)
        ) {
            "Bundled Deadshot keyword asset was generated from a different tokens.txt file."
        }
        val keywordText = appContext.assets.open("audio/deadshot-keywords.txt")
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val tokenPieces = manifest.optJSONArray("token_pieces")
            ?: throw IOException("Bundled Deadshot keyword manifest is missing token pieces.")
        val manifestPieces = (0 until tokenPieces.length()).map { index ->
            tokenPieces.getString(index)
        }
        require(DeadshotWakeWordKeywordValidator.isExpectedDeadshotBpeKeywordFile(
            keywordText = keywordText,
            tokenText = tokenFile.readText(Charsets.UTF_8),
            manifestPhrase = manifest.optString("phrase"),
            manifestPieces = manifestPieces,
        )) {
            "Bundled Deadshot keyword file failed phrase, manifest, or BPE vocabulary validation."
        }

        val temporary = File(directory, "keywords.txt.part")
        val target = File(directory, "keywords.txt")
        temporary.writeText(keywordText, Charsets.UTF_8)
        val expectedKeywordHash = manifest.optString("keyword_file_sha256")
        require(expectedKeywordHash.matches(Regex("[0-9a-fA-F]{64}")) &&
            CancellableFileDigest.sha256(temporary).equals(expectedKeywordHash, true)
        ) {
            temporary.delete()
            throw IOException("Bundled Deadshot keyword file SHA-256 does not match its manifest.")
        }
        try {
            java.nio.file.Files.move(
                temporary.toPath(),
                target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (error: Throwable) {
            temporary.delete()
            throw IOException("Could not atomically install the generated Deadshot keyword file.", error)
        }
    }

    private fun installedWakeWordModel(directory: File): InstalledWakeWordModel {
        val modelDirectory = directory.absolutePath
        val config = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "$modelDirectory/encoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                decoder = "$modelDirectory/decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                joiner = "$modelDirectory/joiner-epoch-12-avg-2-chunk-16-left-64.onnx",
            ),
            tokens = "$modelDirectory/tokens.txt",
            numThreads = 1,
            provider = "cpu",
            modelType = "zipformer2",
        )
        return InstalledWakeWordModel(directory, config, File(directory, "keywords.txt"))
    }

    private suspend fun downloadVerified(packId: String, spec: VerifiedAudioAsset): File {
        val expectedSize = spec.sizeBytes
        val expectedSha256 = spec.sha256?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
        val expectedGitSha1 = spec.gitBlobSha1?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }
        require(expectedSha256 != null || expectedGitSha1 != null) {
            "No trusted integrity identifier is pinned for ${spec.fileName}."
        }
        val maximumSize = expectedSize ?: MAX_SMALL_METADATA_FILE_BYTES
        val destination = File(root, "downloads/${spec.fileName}")
        val partial = File(destination.parentFile, destination.name + ".part")
        if (!destination.parentFile!!.exists() && !destination.parentFile!!.mkdirs()) {
            throw IOException("Could not create model download directory.")
        }

        suspend fun isValid(file: File): Boolean {
            if (!file.isFile || file.length() !in 1L..maximumSize) return false
            if (expectedSize != null && file.length() != expectedSize) return false
            if (expectedSha256 != null &&
                !CancellableFileDigest.sha256(file).equals(expectedSha256, true)
            ) return false
            if (expectedGitSha1 != null && !gitBlobSha1(file).equals(expectedGitSha1, true)) return false
            return true
        }

        if (isValid(destination)) return destination
        if (destination.exists()) destination.delete()
        if (partial.length() > maximumSize) partial.delete()
        if (expectedSize != null && partial.isFile && partial.length() == expectedSize) {
            if (isValid(partial)) {
                if (!partial.renameTo(destination)) throw IOException("Could not promote completed model download.")
                return destination
            }
            partial.delete()
        }

        val existing = partial.length()
        val free = StatFs(root.absolutePath).availableBytes
        require(free >= (maximumSize - existing).coerceAtLeast(0L) + MIN_FREE_STORAGE_BYTES) {
            "Not enough free storage. Keep at least 512 MB free on the phone."
        }

        var connection: HttpURLConnection? = null
        try {
            connection = (URL(spec.url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 45_000
                requestMethod = "GET"
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "DEADSHOT-AI-Android/1.0")
                if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
            }
            val status = connection.responseCode
            if (status == 416) {
                partial.delete()
                throw IOException("Server rejected the saved partial; start the download again.")
            }
            require(status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL) {
                "Model server returned HTTP $status for ${spec.fileName}."
            }
            val append = existing > 0L && status == HttpURLConnection.HTTP_PARTIAL
            if (existing > 0L && !append) partial.delete()
            val offset = if (append) existing else 0L
            var responseTotal = expectedSize
            if (status == HttpURLConnection.HTTP_PARTIAL) {
                val range = ContentRangeParser.parse(connection.getHeaderField("Content-Range").orEmpty())
                    ?: throw IOException("Invalid Content-Range for ${spec.fileName}.")
                require(range.start == offset && range.end == range.total - 1L && range.total <= maximumSize) {
                    "Download range does not match the bounded model asset."
                }
                if (expectedSize != null) require(range.total == expectedSize) {
                    "Download range total does not match the pinned asset size."
                }
                responseTotal = range.total
            } else {
                val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
                if (contentLength > 0L) {
                    require(contentLength <= maximumSize && (expectedSize == null || contentLength == expectedSize)) {
                        "Model server content length does not match the allowed asset size."
                    }
                    responseTotal = contentLength
                }
            }

            connection.inputStream.buffered().use { input ->
                FileOutputStream(partial, append).buffered(COPY_BUFFER_BYTES).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var total = offset
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= maximumSize && (responseTotal == null || total <= responseTotal)) {
                            "Downloaded file exceeded its pinned or bounded size."
                        }
                        output.write(buffer, 0, count)
                        onProgress(AudioModelInstallProgress(packId, spec.fileName, total, responseTotal ?: maximumSize))
                    }
                    output.flush()
                }
            }
            if (responseTotal != null) require(partial.length() == responseTotal) {
                "Download incomplete. Retry later; the verified partial will be resumed."
            }
            if (!isValid(partial)) {
                partial.delete()
                throw IOException("Integrity verification failed for ${spec.fileName}; rejected download deleted.")
            }
            if (destination.exists() && !destination.delete()) throw IOException("Could not replace cached model file.")
            if (!partial.renameTo(destination)) throw IOException("Could not promote verified model file.")
            return destination
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun gitBlobSha1(file: File): String = withContext(Dispatchers.IO) {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun extractVerifiedKwsArchive(archive: File, destination: File) {
        val allowed = requiredKwsFiles().toSet()
        var totalExtracted = 0L
        val seen = HashSet<String>()
        TarArchiveInputStream(
            BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive)), true)
        ).use { tar ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = tar.nextTarEntry ?: break
                val rawName = entry.name.replace('\\', '/')
                require(!rawName.startsWith('/') && !Regex("(^|/)\\.\\.(/|$)").containsMatchIn(rawName)) {
                    "Unsafe path in Wake Word archive."
                }
                require(!entry.isSymbolicLink && !entry.isLink) {
                    "Links are not allowed in Wake Word model archives."
                }
                if (entry.isDirectory) continue
                require(entry.isFile) { "Unsupported archive entry type." }
                val name = rawName.substringAfterLast('/')
                if (name !in allowed) continue
                require(seen.add(name)) { "Duplicate model file in Wake Word archive: $name" }
                require(entry.size in 1..MAX_SINGLE_MODEL_FILE_BYTES) {
                    "Wake Word archive entry size is outside the allowed limit."
                }
                totalExtracted += entry.size
                require(totalExtracted <= MAX_TOTAL_MODEL_BYTES) {
                    "Wake Word archive expands beyond the allowed storage limit."
                }
                val outputFile = File(destination, name)
                FileOutputStream(outputFile).buffered().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var written = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = tar.read(buffer)
                        if (count < 0) break
                        written += count
                        require(written <= entry.size && written <= MAX_SINGLE_MODEL_FILE_BYTES) {
                            "Wake Word archive entry expanded beyond its declared size."
                        }
                        output.write(buffer, 0, count)
                    }
                    require(written == entry.size) { "Truncated Wake Word model archive entry." }
                }
            }
        }
        require(seen.containsAll(allowed)) {
            "Wake Word archive did not contain every required model file."
        }
    }

    private suspend fun verifyBundledWakeWordModelAssets(
        staging: File,
        requiredFiles: List<String>,
        expectedArchiveSha256: String,
    ) {
        val manifestPath = "audio/models/wake-word/deadshot-en/model-manifest.json"
        val manifest = appContext.assets.open(manifestPath).bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
        require(manifest.optString("model_id") == "deadshot-en-zipformer2") {
            "Bundled Wake Word model ID does not match the pinned runtime."
        }
        require(manifest.optString("archive_sha256").equals(expectedArchiveSha256, true)) {
            "Bundled Wake Word model manifest does not match the pinned archive."
        }
        val entries = manifest.optJSONArray("files")
            ?: throw IOException("Bundled Wake Word model manifest has no file list.")
        val expected = (0 until entries.length()).map { entries.getJSONObject(it) }
            .associateBy { it.optString("file") }
        requiredFiles.forEach { name ->
            val entry = expected[name] ?: throw IOException("Wake Word manifest is missing $name.")
            val file = File(staging, name)
            val expectedSize = entry.optLong("size_bytes", -1L)
            val expectedSha = entry.optString("sha256")
            require(file.isFile && expectedSize > 0L && file.length() == expectedSize) {
                "Bundled Wake Word asset $name has an invalid size."
            }
            require(expectedSha.matches(Regex("[a-fA-F0-9]{64}")) &&
                CancellableFileDigest.sha256(file).equals(expectedSha, true)
            ) { "Bundled Wake Word asset $name failed SHA-256 verification." }
        }
    }

    private fun hasBundledAsset(assetPath: String): Boolean {
        val separator = assetPath.lastIndexOf('/')
        if (separator <= 0 || separator == assetPath.lastIndex) return false
        val directory = assetPath.substring(0, separator)
        val fileName = assetPath.substring(separator + 1)
        return appContext.assets.list(directory)?.contains(fileName) == true
    }

    private fun copyBundledAsset(assetPath: String, destination: File) {
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create app-private bundled audio model directory.")
        }
        appContext.assets.open(assetPath).buffered().use { input ->
            FileOutputStream(destination).buffered(COPY_BUFFER_BYTES).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.flush()
            }
        }
    }
    private fun requiredKwsFiles() = listOf(
        "encoder-epoch-12-avg-2-chunk-16-left-64.onnx",
        "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
        "joiner-epoch-12-avg-2-chunk-16-left-64.onnx",
        "tokens.txt",
        "keywords.txt",
    )

    companion object {
        private const val VERIFIED_MARKER = ".deadshot-audio-verified"
        private const val COPY_BUFFER_BYTES = 128 * 1024
        private const val MIN_FREE_STORAGE_BYTES = 512L * 1024L * 1024L
        private const val MAX_SINGLE_MODEL_FILE_BYTES = 32L * 1024L * 1024L
        private const val MAX_TOTAL_MODEL_BYTES = 64L * 1024L * 1024L
        private const val MAX_SMALL_METADATA_FILE_BYTES = 64L * 1024L
    }
}
