package com.deadshot.ai.core.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.app.ActivityManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.StatFs
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import com.deadshot.ai.core.io.CancellableFileDigest
import kotlin.math.sqrt

data class OfflineTranscription(val text: String, val language: String)

internal data class HttpContentRange(val start: Long, val end: Long, val total: Long)

internal object ContentRangeParser {
    private val pattern = Regex("""^bytes\s+(\d+)-(\d+)/(\d+)$""", RegexOption.IGNORE_CASE)

    fun parse(value: String): HttpContentRange? {
        val match = pattern.matchEntire(value.trim()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        if (start > end || end >= total || total <= 0L) return null
        return HttpContentRange(start, end, total)
    }
}

/** CPU-only multilingual Whisper Tiny ASR using sherpa-onnx. */
class OfflineAsrRuntime(context: Context) {
    private val appContext = context.applicationContext
    private val modelDirectory = File(appContext.filesDir, "asr/whisper-tiny").apply {
        if (!exists() && !mkdirs()) throw IOException("Could not create private ASR model storage.")
    }
    // Keep downloads from replacing model files while a recording or decode uses them.
    private val modelAccessMutex = Mutex()
    private val downloadMutex = Mutex()
    private val recognizerMutex = Mutex()
    @Volatile private var verifiedForProcess = false
    private val verifiedMarker = File(modelDirectory, ".whisper-tiny-verified")

    private data class AssetSpec(val name: String, val size: Long, val sha256: String)

    private val assets = listOf(
        AssetSpec("tiny-encoder.int8.onnx", 12_937_772L, "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434"),
        AssetSpec("tiny-decoder.int8.onnx", 89_855_401L, "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925"),
        AssetSpec("tiny-tokens.txt", 816_730L, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126")
    )

    val isInstalled: Boolean
        get() = verifiedMarker.isFile &&
            runCatching { verifiedMarker.readText(Charsets.UTF_8) == MODEL_REVISION }.getOrDefault(false) &&
            assets.all { spec ->
            val file = File(modelDirectory, spec.name)
            file.isFile && file.length() == spec.size
        }

    val installedSizeBytes: Long
        get() = assets.sumOf { spec -> File(modelDirectory, spec.name).takeIf { it.isFile }?.length() ?: 0L }

    /** Install the Whisper Tiny ASR pack bundled in the APK, without a user download. */
    suspend fun installBundledModel(): Boolean = modelAccessMutex.withLock {
        downloadMutex.withLock {
            withContext(Dispatchers.IO) {
                if (isInstalled) {
                    ensureVerifiedAssets()
                    return@withContext true
                }
                verifiedMarker.delete()
                assets.forEach { spec ->
                    val assetPath = "audio/models/whisper-tiny/${spec.name}"
                    val temporary = File(modelDirectory, "${spec.name}.bundle.part")
                    val destination = File(modelDirectory, spec.name)
                    temporary.delete()
                    appContext.assets.open(assetPath).buffered().use { input ->
                        FileOutputStream(temporary).buffered(COPY_BUFFER_BYTES).use { output ->
                            val buffer = ByteArray(COPY_BUFFER_BYTES)
                            var copied = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                require(copied <= spec.size) { "Bundled ASR asset ${spec.name} exceeded its pinned size." }
                                output.write(buffer, 0, count)
                            }
                            output.flush()
                        }
                    }
                    if (temporary.length() != spec.size ||
                        !CancellableFileDigest.sha256(temporary).equals(spec.sha256, ignoreCase = true)
                    ) {
                        temporary.delete()
                        throw IOException("Bundled ASR asset ${spec.name} failed its pinned integrity check.")
                    }
                    if (destination.exists() && !destination.delete()) {
                        temporary.delete()
                        throw IOException("Could not replace the old ASR file ${spec.name}.")
                    }
                    if (!temporary.renameTo(destination)) {
                        temporary.delete()
                        throw IOException("Could not install bundled ASR file ${spec.name}.")
                    }
                }
                verifiedMarker.writeText(MODEL_REVISION, Charsets.UTF_8)
                verifiedForProcess = true
                require(isInstalled) { "Bundled Whisper Tiny ASR pack is incomplete." }
                true
            }
        }
    }
    suspend fun downloadModel() = modelAccessMutex.withLock {
        downloadMutex.withLock { withContext(Dispatchers.IO) {
        val remainingBytes = assets.sumOf { spec ->
            val destination = File(modelDirectory, spec.name)
            if (destination.isFile && destination.length() == spec.size &&
                CancellableFileDigest.sha256(destination).equals(spec.sha256, ignoreCase = true)
            ) {
                0L
            } else {
                val partial = File(modelDirectory, spec.name + ".part")
                val partialBytes = partial.takeIf { it.isFile }?.length() ?: 0L
                if (partialBytes in 1 until spec.size) spec.size - partialBytes else spec.size
            }
        }
        require(StatFs(modelDirectory.absolutePath).availableBytes >= remainingBytes + MINIMUM_FREE_SPACE_BYTES) {
            "Not enough storage for the remaining offline speech model files. Keep at least 512 MB free."
        }
        verifiedMarker.delete()
        assets.forEach { downloadVerified(it) }
        verifiedMarker.writeText(MODEL_REVISION, Charsets.UTF_8)
        verifiedForProcess = true
        require(isInstalled) { "Offline ASR files were downloaded but the model pack is incomplete." }
        }
        } }

    private suspend fun downloadVerified(spec: AssetSpec) = withContext(Dispatchers.IO) {
        val destination = File(modelDirectory, spec.name)
        if (destination.isFile && destination.length() == spec.size &&
            CancellableFileDigest.sha256(destination).equals(spec.sha256, ignoreCase = true)
        ) return@withContext

        val partial = File(modelDirectory, spec.name + ".part")
        if (partial.length() > spec.size) partial.delete()
        if (partial.isFile && partial.length() == spec.size) {
            if (CancellableFileDigest.sha256(partial).equals(spec.sha256, ignoreCase = true)) {
                if (destination.exists() && !destination.delete()) throw IOException("Could not replace ${spec.name}.")
                if (!partial.renameTo(destination)) throw IOException("Could not install completed ASR file ${spec.name}.")
                return@withContext
            }
            partial.delete()
        }
        val existing = partial.length()
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("$MODEL_BASE_URL/${spec.name}").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 45_000
                requestMethod = "GET"
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "DEADSHOT-AI-Android/1.0")
                if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
            }
            val code = connection.responseCode
            if (code == 416) {
                partial.delete()
                throw IOException("Saved ASR partial for ${spec.name} was rejected; retry the download.")
            }
            require(code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                "ASR model server returned HTTP $code for ${spec.name}."
            }
            val append = existing > 0L && code == HttpURLConnection.HTTP_PARTIAL
            if (existing > 0L && !append) partial.delete()
            val offset = if (append) existing else 0L
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                val range = ContentRangeParser.parse(connection.getHeaderField("Content-Range").orEmpty())
                    ?: throw IOException("ASR server returned an invalid Content-Range header.")
                require(
                    range.start == offset &&
                        range.end == spec.size - 1L &&
                        range.total == spec.size
                ) {
                    "ASR model download range does not match the remaining bytes of the pinned file."
                }
                val responseLength = connection.getHeaderFieldLong("Content-Length", -1L)
                if (responseLength >= 0L) {
                    require(responseLength == range.end - range.start + 1L) {
                        "ASR Content-Length did not match the returned byte range."
                    }
                }
            }

            connection.inputStream.buffered().use { input ->
                FileOutputStream(partial, append).buffered(COPY_BUFFER_BYTES).use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var total = offset
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= spec.size) { "ASR model ${spec.name} exceeded its pinned size." }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
            require(partial.length() == spec.size) { "ASR model ${spec.name} is incomplete. Retry to resume the download." }
            if (!CancellableFileDigest.sha256(partial).equals(spec.sha256, ignoreCase = true)) {
                partial.delete()
                throw IOException("ASR model ${spec.name} failed SHA-256 verification; the rejected partial was deleted.")
            }
            if (destination.exists() && !destination.delete()) throw IOException("Could not replace ${spec.name}.")
            if (!partial.renameTo(destination)) throw IOException("Could not install verified ASR model ${spec.name}.")
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Re-hashes every Whisper file before Security advertises the pack as ready.
     * This runs off the main thread and serializes with model download/inference.
     */
    suspend fun verifyInstalled(): Boolean = modelAccessMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isInstalled) return@withContext false
            verifiedForProcess = false
            try {
                ensureVerifiedAssets()
                true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                verifiedForProcess = false
                verifiedMarker.delete()
                false
            }
        }
    }

    private suspend fun ensureVerifiedAssets() = withContext(Dispatchers.IO) {
        if (verifiedForProcess) return@withContext
        assets.forEach { spec ->
            val file = File(modelDirectory, spec.name)
            if (!file.isFile || file.length() != spec.size ||
                !CancellableFileDigest.sha256(file).equals(spec.sha256, ignoreCase = true)
            ) {
                verifiedMarker.delete()
                throw IOException("Offline ASR model file ${spec.name} failed its integrity check.")
            }
        }
        verifiedForProcess = true
    }

    /** Records one utterance, ending after a silence tail or 15 seconds. */
    suspend fun recordAndTranscribe(onStatus: (String) -> Unit = {}): OfflineTranscription =
        modelAccessMutex.withLock { withContext(Dispatchers.IO) {
            require(isInstalled) { "Download the offline Whisper Tiny speech model first." }
            ensureVerifiedAssets()
            requireMemoryHeadroom()
            // Microphone permission is runtime-controlled and may be revoked at any time.
            // Check it at the point of use, not only in the UI/service that launched ASR.
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw SecurityException("Microphone permission is not granted. Enable RECORD_AUDIO to use offline speech recognition.")
            }
            val sampleRate = SAMPLE_RATE
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            require(minBuffer > 0) { "Android could not allocate the microphone input buffer." }
            val buffer = ShortArray(FRAME_SAMPLES)
            val audio = ArrayList<Float>(sampleRate * MAX_RECORD_SECONDS)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer * 2, buffer.size * 2)
                )
            } catch (error: SecurityException) {
                throw IOException("Microphone permission was revoked before offline recording could start.", error)
            }
            require(recorder.state == AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                "Android microphone could not be initialized."
            }

            var speechStarted = false
            var trailingSilenceSamples = 0
            try {
                if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    throw SecurityException("Microphone permission was revoked before recording started.")
                }
                recorder.startRecording()
                onStatus("Listening offline… speak now.")
                while (audio.size < sampleRate * MAX_RECORD_SECONDS) {
                    currentCoroutineContext().ensureActive()
                    if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        throw SecurityException("Microphone permission was revoked during recording.")
                    }
                    val read = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (read < 0) throw IOException("Microphone read failed with code $read.")
                    if (read == 0) continue
                    var energy = 0.0
                    for (index in 0 until read) {
                        val value = buffer[index].toInt()
                        energy += value.toDouble() * value.toDouble()
                        audio.add(value / 32768.0f)
                    }
                    val rms = sqrt(energy / read) / 32768.0
                    if (rms >= SPEECH_RMS_THRESHOLD) {
                        speechStarted = true
                        trailingSilenceSamples = 0
                    } else if (speechStarted) {
                        trailingSilenceSamples += read
                        if (trailingSilenceSamples >= sampleRate * SILENCE_TAIL_SECONDS) break
                    } else if (audio.size >= sampleRate * INITIAL_SPEECH_TIMEOUT_SECONDS) {
                        break
                    }
                }
            } catch (error: SecurityException) {
                throw IOException("Microphone permission changed while offline speech was being recorded.", error)
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
            }

            require(speechStarted) { "No speech was detected. Speak a little louder and try again." }
            require(audio.size >= sampleRate / 2) { "No usable microphone audio was captured." }
            requireMemoryHeadroom()
            onStatus("Transcribing on-device…")
            val samples = FloatArray(audio.size) { audio[it] }
            recognizerMutex.withLock {
                withContext(Dispatchers.Default) {
                    val modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = File(modelDirectory, assets[0].name).absolutePath,
                            decoder = File(modelDirectory, assets[1].name).absolutePath,
                            language = "",
                            task = "transcribe",
                            tailPaddings = 1000
                        ),
                        tokens = File(modelDirectory, assets[2].name).absolutePath,
                        numThreads = INFERENCE_THREADS,
                        provider = "cpu",
                        modelType = "whisper"
                    )
                    val recognizer = OfflineRecognizer(
                        config = OfflineRecognizerConfig(
                            featConfig = FeatureConfig(sampleRate = sampleRate, featureDim = 80),
                            modelConfig = modelConfig,
                            decodingMethod = "greedy_search"
                        )
                    )
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(samples, sampleRate = sampleRate)
                        recognizer.decode(stream)
                        val result = recognizer.getResult(stream)
                        OfflineTranscription(result.text.trim(), result.lang)
                    } finally {
                        stream.release()
                        recognizer.release()
                    }
                }
            }
        } }

    /**
     * Transcribes an utterance already captured by DeadshotAudioCaptureService.
     * This path does not open a second AudioRecord, so Always-Ready mode keeps one mic owner.
     */
    suspend fun transcribeSamples(samples: FloatArray): OfflineTranscription =
        modelAccessMutex.withLock { withContext(Dispatchers.IO) {
            require(isInstalled) { "Download the offline Whisper Tiny speech model first." }
            require(samples.size in (SAMPLE_RATE / 2)..(SAMPLE_RATE * MAX_RECORD_SECONDS)) {
                "Speech utterance must be between 0.5 and 15 seconds."
            }
            ensureVerifiedAssets()
            requireMemoryHeadroom()
            recognizerMutex.withLock {
                withContext(Dispatchers.Default) {
                    val modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = File(modelDirectory, assets[0].name).absolutePath,
                            decoder = File(modelDirectory, assets[1].name).absolutePath,
                            language = "",
                            task = "transcribe",
                            tailPaddings = 1000
                        ),
                        tokens = File(modelDirectory, assets[2].name).absolutePath,
                        numThreads = INFERENCE_THREADS,
                        provider = "cpu",
                        modelType = "whisper"
                    )
                    val recognizer = OfflineRecognizer(
                        config = OfflineRecognizerConfig(
                            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                            modelConfig = modelConfig,
                            decodingMethod = "greedy_search"
                        )
                    )
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                        recognizer.decode(stream)
                        val result = recognizer.getResult(stream)
                        OfflineTranscription(result.text.trim(), result.lang)
                    } finally {
                        stream.release()
                        recognizer.release()
                    }
                }
            }
        } }

    private fun requireMemoryHeadroom() {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        require(memory.availMem >= MINIMUM_AVAILABLE_RAM_BYTES) {
            "Not enough free RAM for offline Whisper Tiny. Close other apps and retry."
        }
    }

    companion object {
        private const val MODEL_REVISION = "65176e2deb88badc814a94058666cadccc29b61c"
        private const val MODEL_BASE_URL =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/65176e2deb88badc814a94058666cadccc29b61c"
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320
        private const val MAX_RECORD_SECONDS = 15
        private const val INITIAL_SPEECH_TIMEOUT_SECONDS = 7
        private const val SILENCE_TAIL_SECONDS = 1.2
        private const val SPEECH_RMS_THRESHOLD = 0.012
        private const val INFERENCE_THREADS = 2
        private const val COPY_BUFFER_BYTES = 128 * 1024
        private const val MINIMUM_FREE_SPACE_BYTES = 512L * 1024L * 1024L
        private const val MINIMUM_AVAILABLE_RAM_BYTES = 768L * 1024L * 1024L
    }
}
