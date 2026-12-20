package com.deadshot.ai.core.audio

import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.provider.MediaStore
import android.provider.Settings
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.DeadshotBrain
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.device.AccessibilityDiagnosticAction
import com.deadshot.ai.core.device.DeadshotAccessibilityService
import com.deadshot.ai.core.device.DeviceOwnerCommand
import com.deadshot.ai.core.device.DeviceOwnerCommandParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Segments the post-wake command from the existing shared 16 kHz stream.
 * It uses a lightweight energy/silence gate so no second microphone is opened
 * and no additional VAD model is required for basic command capture.
 */
class SharedStreamCommandTranscriber(
    private val asr: OfflineAsrRuntime,
    private val scope: CoroutineScope,
    private val onTranscript: suspend (OfflineTranscription) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val onCommandComplete: () -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val processing = AtomicBoolean(false)
    private val lock = Any()
    private val preRoll = ArrayDeque<FloatArray>()
    private val utterance = ArrayList<FloatArray>()
    private var speechStarted = false
    private var elapsedSinceWake = 0
    private var trailingSilence = 0
    private var utteranceSamples = 0

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || processing.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return
        var completed: FloatArray? = null
        var timedOut = false
        synchronized(lock) {
            if (closed.get() || processing.get()) return
            val frame = samples.copyOf()
            val voice = rms(frame) >= SPEECH_RMS_THRESHOLD
            if (!speechStarted) {
                elapsedSinceWake += frame.size
                preRoll.addLast(frame)
                while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                if (voice) {
                    speechStarted = true
                    while (preRoll.isNotEmpty()) {
                        val item = preRoll.removeFirst()
                        utterance.add(item)
                        utteranceSamples += item.size
                    }
                } else if (elapsedSinceWake >= SAMPLE_RATE * INITIAL_SPEECH_TIMEOUT_SECONDS) {
                    resetLocked()
                    timedOut = true
                }
            } else {
                utterance.add(frame)
                utteranceSamples += frame.size
                if (voice) trailingSilence = 0 else trailingSilence += frame.size
                if (trailingSilence >= SAMPLE_RATE * SILENCE_TAIL_SECONDS ||
                    utteranceSamples >= SAMPLE_RATE * MAX_COMMAND_SECONDS
                ) {
                    if (utteranceSamples >= SAMPLE_RATE / 2) {
                        completed = flattenLocked()
                        processing.set(true)
                    } else {
                        resetLocked()
                        timedOut = true
                    }
                }
            }
        }
        if (timedOut) onCommandComplete()
        val samplesToTranscribe = completed ?: return
        scope.launch {
            try {
                val result = asr.transcribeSamples(samplesToTranscribe)
                if (!closed.get() && result.text.isNotBlank()) onTranscript(result)
            } catch (error: Throwable) {
                if (!closed.get()) onError(error)
            } finally {
                synchronized(lock) { resetLocked() }
                processing.set(false)
                if (!closed.get()) onCommandComplete()
            }
        }
    }

    private fun flattenLocked(): FloatArray {
        val result = FloatArray(utteranceSamples)
        var offset = 0
        utterance.forEach { frame ->
            val count = minOf(frame.size, result.size - offset)
            if (count > 0) {
                frame.copyInto(result, offset, 0, count)
                offset += count
            }
        }
        return if (offset == result.size) result else result.copyOf(offset)
    }

    private fun resetLocked() {
        preRoll.clear()
        utterance.clear()
        speechStarted = false
        elapsedSinceWake = 0
        trailingSilence = 0
        utteranceSamples = 0
    }

    private fun rms(samples: FloatArray): Float {
        var energy = 0.0
        samples.forEach { energy += it.toDouble() * it.toDouble() }
        return sqrt(energy / samples.size).toFloat()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) synchronized(lock) { resetLocked() }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val PRE_ROLL_FRAMES = 3 // 300 ms at 100 ms per capture frame
        private const val INITIAL_SPEECH_TIMEOUT_SECONDS = 7
        private const val SILENCE_TAIL_SECONDS = 1.2
        private const val MAX_COMMAND_SECONDS = 15
        private const val SPEECH_RMS_THRESHOLD = 0.012f
    }
}

/**
 * Silero-backed post-wake command segmenter using the already shared 16 kHz stream.
 * The VAD owns no microphone and emits bounded speech segments directly to Whisper.
 */
class SileroVadCommandTranscriber(
    modelPath: String,
    private val asr: OfflineAsrRuntime,
    private val scope: CoroutineScope,
    private val onTranscript: suspend (OfflineTranscription) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val onCommandComplete: () -> Unit,
) : AudioFrameProcessor, Closeable {
    private val closed = AtomicBoolean(false)
    private val processing = AtomicBoolean(false)
    private val timeoutSignalled = AtomicBoolean(false)
    private val elapsedSamples = java.util.concurrent.atomic.AtomicLong(0L)

    private lateinit var vad: SherpaSileroVadProcessor

    init {
        vad = SherpaSileroVadProcessor(modelPath) { segment, sampleRate ->
            if (closed.get() || sampleRate != SAMPLE_RATE) return@SherpaSileroVadProcessor
            if (segment.size < MIN_SEGMENT_SAMPLES) {
                // Ignore a very short false trigger and re-arm KWS immediately.
                vad.reset()
                completeCommand()
                return@SherpaSileroVadProcessor
            }
            if (!processing.compareAndSet(false, true)) return@SherpaSileroVadProcessor

            elapsedSamples.set(0L)
            timeoutSignalled.set(false)
            val ownedSegment = segment.copyOf()
            scope.launch {
                try {
                    val result = asr.transcribeSamples(ownedSegment)
                    if (!closed.get() && result.text.isNotBlank()) onTranscript(result)
                } catch (error: Throwable) {
                    if (!closed.get()) onError(error)
                } finally {
                    processing.set(false)
                    if (!closed.get()) {
                        vad.reset()
                        completeCommand()
                    }
                }
            }
        }
    }

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || processing.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return
        val elapsed = elapsedSamples.addAndGet(samples.size.toLong())
        if (elapsed >= MAX_COMMAND_CAPTURE_SAMPLES && !processing.get() &&
            timeoutSignalled.compareAndSet(false, true)
        ) {
            // A wake phrase with no follow-up speech must not leave the coordinator
            // waiting forever. The bounded VAD is reset before KWS is re-armed.
            vad.reset()
            completeCommand()
            return
        }
        runCatching { vad.onAudioFrame(samples, sampleRate) }
            .onFailure { error ->
                if (!closed.get()) onError(error)
                if (!closed.get() && !processing.get()) {
                    vad.reset()
                    completeCommand()
                }
            }
    }

    private fun completeCommand() {
        elapsedSamples.set(0L)
        timeoutSignalled.set(false)
        onCommandComplete()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) vad.close()
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MIN_SEGMENT_SAMPLES = 8_000 // Reject segments shorter than 500 ms.
        private const val MAX_COMMAND_CAPTURE_SECONDS = 20L
        private const val MAX_COMMAND_CAPTURE_SAMPLES = SAMPLE_RATE * MAX_COMMAND_CAPTURE_SECONDS
    }
}

/** Service lifecycle bridge: only the foreground service owns the mic; runtime supplies processors. */
interface AudioIntelligenceSessionFactory {
    suspend fun create(context: Context, scope: CoroutineScope): Closeable?

    /**
     * Mandatory synchronous preflight before Android is allowed to open the microphone.
     * Every implementation must explicitly prove its engine readiness; there is no permissive default.
     */
    fun validateBeforeCapture()
}

object AudioIntelligenceServiceBridge {
    @Volatile
    var factory: AudioIntelligenceSessionFactory? = null
}

/**
 * Refuse to arm a background microphone session when the local Master Brain is unavailable.
 * This prevents the wake-word pipeline from accepting commands it cannot answer locally.
 */
internal fun requireVoiceMasterBrainReady(brain: DeadshotBrain) {
    check(brain.health().localModelReady) {
        "DEADSHOT voice control requires the local Qwen3.5-2B Master Brain. Load the Master Brain before enabling Always-Ready listening."
    }
}

/** Creates the local wake/ASR pipeline only after owner consent and verified assets. */
class DeadshotAudioSessionFactory(
    private val installer: AudioModelPackInstaller,
    private val asr: OfflineAsrRuntime,
    private val brain: DeadshotBrain,
) : AudioIntelligenceSessionFactory {
    override fun validateBeforeCapture() = requireVoiceMasterBrainReady(brain)

    override suspend fun create(context: Context, scope: CoroutineScope): Closeable? {
        requireVoiceMasterBrainReady(brain)
        // All voice model weights are bundled in the APK. First activation copies
        // them into app-private storage and verifies the pinned hashes; it does not
        // prompt the owner for a separate audio-model download.
        if (!asr.verifyInstalled()) {
            asr.installBundledModel()
        }
        val wakeModel = installer.installedWakeWordModelOrNull()
            ?: installer.installWakeWordPack()
        val sileroModel = installer.installedSileroVadModelOrNull()
            ?: runCatching { installer.installSileroVadPack() }.getOrNull()
        val environmentModel = if (AudioMonitoringPreferences.isEnvironmentMonitoringEnabled(context)) {
            installer.installedEnvironmentalSoundModelOrNull()
        } else null
        val environmentProcessor = environmentModel?.let { model ->
            SherpaEnvironmentalSoundProcessor(
                modelPath = model.modelFile.absolutePath,
                labelsPath = model.labelsFile.absolutePath,
                onEvents = { detected ->
                    val relevant = detected.filter { event ->
                        AudioModelPackCatalog.monitoredSoundLabels.contains(event.label)
                    }
                    if (relevant.isNotEmpty()) {
                        val description = relevant.joinToString("; ") {
                            "${it.label} (confidence ${"%.2f".format(it.confidence)})"
                        }
                        scope.launch {
                            val interactionId = AudioUiStateStore.environmentalEvent(description)
                            try {
                                val response = brain.generate(
                                    ModelRequest(
                                        prompt = "DEADSHOT detected these environmental audio labels from the owner's explicitly enabled local sound monitor: $description. Treat them as probabilistic sound classifications, not confirmed emergencies. Briefly explain what may have happened and do not take external actions.",
                                        sensitivity = DataSensitivity.PERSONAL,
                                    )
                                ).getOrThrow()
                                AudioUiStateStore.response(interactionId, response.text)
                            } catch (error: Throwable) {
                                AudioUiStateStore.error("Could not analyze environmental sound event: ${error.message ?: "unknown error"}")
                            }
                        }
                    }
                },
            )
        }
        lateinit var coordinator: AudioIntelligenceCoordinator
        val onTranscript: suspend (OfflineTranscription) -> Unit = { transcription ->
            val interactionId = AudioUiStateStore.transcript(transcription.text)
            // This path runs only after the local DEADSHOT wake-word detector.
            // Execute exact allowlisted no-root actions; never execute model-generated plans.
            val deviceCommand = DeviceOwnerCommandParser.parseAfterWake(transcription.text)
            val responseText = if (deviceCommand != null) {
                when (deviceCommand) {
                    DeviceOwnerCommand.INSPECT_SCREEN -> {
                        if (!DeadshotAccessibilityService.isConnected(context)) {
                            "Phone Control is not connected. Enable DEADSHOT AI Phone Control in Android Accessibility Settings, then try again."
                        } else {
                            val visibleText = DeadshotAccessibilityService.inspectVisibleScreenText(context)
                            if (visibleText == null) {
                                "I could not access the current screen. Check that Phone Control is connected and the screen is not protected."
                            } else {
                                brain.generate(
                                    ModelRequest(
                                        prompt = "The owner explicitly asked DEADSHOT to inspect the current foreground screen. Explain only the accessible screen text below. Do not infer hidden content or perform actions.\n\n$visibleText",
                                        sensitivity = DataSensitivity.CONFIDENTIAL,
                                    )
                                ).getOrThrow().text
                            }
                        }
                    }
                    DeviceOwnerCommand.OPEN_SETTINGS,
                    DeviceOwnerCommand.OPEN_CAMERA,
                    DeviceOwnerCommand.OPEN_PHONE,
                    DeviceOwnerCommand.OPEN_GALLERY,
                    DeviceOwnerCommand.OPEN_FILES -> {
                        if (DeviceSafeAppLauncher.launch(context, deviceCommand)) {
                            when (deviceCommand) {
                                DeviceOwnerCommand.OPEN_SETTINGS -> "Opening Android Settings."
                                DeviceOwnerCommand.OPEN_CAMERA -> "Opening the camera. DEADSHOT will not capture a photo unless you do so."
                                DeviceOwnerCommand.OPEN_PHONE -> "Opening the dialer. No number has been entered and no call will be placed."
                                DeviceOwnerCommand.OPEN_GALLERY -> "Opening the image picker."
                                DeviceOwnerCommand.OPEN_FILES -> "Opening the Android file picker. You choose which file to share or open."
                                else -> "Opening the requested Android app."
                            }
                        } else {
                            "Android has no available app to handle this request, or the request was blocked."
                        }
                    }
                    else -> {
                        if (!DeadshotAccessibilityService.isConnected(context)) {
                            "Phone Control is not connected. Enable DEADSHOT AI Phone Control in Android Accessibility Settings, then try again."
                        } else {
                            val action = when (deviceCommand) {
                                DeviceOwnerCommand.BACK -> AccessibilityDiagnosticAction.BACK
                                DeviceOwnerCommand.HOME -> AccessibilityDiagnosticAction.HOME
                                DeviceOwnerCommand.RECENTS -> AccessibilityDiagnosticAction.RECENTS
                                DeviceOwnerCommand.NOTIFICATIONS -> AccessibilityDiagnosticAction.NOTIFICATIONS
                                DeviceOwnerCommand.QUICK_SETTINGS -> AccessibilityDiagnosticAction.QUICK_SETTINGS
                                else -> error("Unsupported diagnostic action.")
                            }
                            if (DeadshotAccessibilityService.performDiagnosticAction(context, action)) {
                                "Done. Android accepted the ${deviceCommand.name.lowercase().replace('_', ' ')} command."
                            } else {
                                "Android did not accept that phone-control action. Check the Accessibility service status and try again."
                            }
                        }
                    }
                }
            } else {
                brain.generate(
                    ModelRequest(
                        prompt = "The owner spoke this voice command to DEADSHOT. Understand the request and respond naturally.\n\nVoice transcript: ${transcription.text}",
                        sensitivity = DataSensitivity.PERSONAL,
                    )
                ).getOrThrow().text
            }
            AudioUiStateStore.response(interactionId, responseText)
        }
        val onError: (Throwable) -> Unit = { error ->
            AudioUiStateStore.error("Voice command failed: ${error.message ?: "unknown error"}")
        }
        val onCommandComplete: () -> Unit = { coordinator.finishCommand() }
        val commandTranscriber: AudioFrameProcessor = if (sileroModel != null) {
            SileroVadCommandTranscriber(
                modelPath = sileroModel.modelFile.absolutePath,
                asr = asr,
                scope = scope,
                onTranscript = onTranscript,
                onError = onError,
                onCommandComplete = onCommandComplete,
            )
        } else {
            // Safe fallback if the bundled Silero VAD asset cannot be verified or installed.
            SharedStreamCommandTranscriber(
                asr = asr,
                scope = scope,
                onTranscript = onTranscript,
                onError = onError,
                onCommandComplete = onCommandComplete,
            )
        }
        val wakeProcessor = SherpaWakeWordProcessor(
            modelConfig = wakeModel.config,
            keywordsFile = wakeModel.keywordsFile.absolutePath,
            onWakeWord = { phrase -> coordinator.onWakeWordDetected(phrase) },
        )
        coordinator = AudioIntelligenceCoordinator(
            wakeWordProcessor = wakeProcessor,
            commandVadProcessor = commandTranscriber,
            environmentProcessor = environmentProcessor,
            onWakeWord = { AudioUiStateStore.listening() },
        )
        coordinator.attach()
        coordinator.setEnvironmentMonitoring(environmentProcessor != null)
        AudioUiStateStore.armed()
        return coordinator
    }
}
