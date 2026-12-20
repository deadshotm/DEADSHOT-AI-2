package com.deadshot.ai.core.audio

import android.content.Context
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.DeadshotBrain
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.device.AccessibilityDiagnosticAction
import com.deadshot.ai.core.device.DeadshotAccessibilityService
import com.deadshot.ai.core.device.DeviceOwnerCommand
import com.deadshot.ai.core.device.DeviceOwnerCommandParser
import kotlinx.coroutines.CancellationException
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
    private val commandActive = AtomicBoolean(false)
    private val fallbackMode = AtomicBoolean(false)
    private val timeoutSignalled = AtomicBoolean(false)
    private val elapsedSamples = java.util.concurrent.atomic.AtomicLong(0L)

    private lateinit var vad: SherpaSileroVadProcessor
    private val fallbackTranscriber = SharedStreamCommandTranscriber(
        asr = asr,
        scope = scope,
        onTranscript = onTranscript,
        onError = onError,
        onCommandComplete = onCommandComplete,
    )

    init {
        vad = SherpaSileroVadProcessor(
            modelPath = modelPath,
            onProcessingError = { error ->
                if (!closed.get() && fallbackMode.compareAndSet(false, true)) {
                    // A native VAD failure affects this session, not future audio
                    // capture. Finish the active command, then use the bounded
                    // energy/silence segmenter for subsequent wake commands.
                    runCatching { onError(error) }
                    if (!processing.get()) completeCommand()
                }
            }
        ) { segment, sampleRate ->
            if (closed.get() || !commandActive.get() || sampleRate != SAMPLE_RATE) {
                return@SherpaSileroVadProcessor
            }
            if (segment.size < MIN_SEGMENT_SAMPLES) {
                // Ignore a very short false trigger and re-arm KWS immediately.
                vad.resetAndResume()
                completeCommand()
                return@SherpaSileroVadProcessor
            }
            if (!processing.compareAndSet(false, true)) return@SherpaSileroVadProcessor

            // Stop Silero from collecting the remaining queued frames while Whisper
            // handles this segment. The processor discards stale frames and resets
            // before it is allowed to process another command.
            vad.pause()
            elapsedSamples.set(0L)
            timeoutSignalled.set(false)
            val ownedSegment = segment.copyOf()
            scope.launch {
                try {
                    val result = asr.transcribeSamples(ownedSegment)
                    if (!closed.get() && result.text.isNotBlank()) onTranscript(result)
                } catch (error: Throwable) {
                    if (!closed.get()) runCatching { onError(error) }
                } finally {
                    if (!closed.get()) {
                        if (!fallbackMode.get()) vad.resetAndResume()
                        processing.set(false)
                        completeCommand()
                    } else {
                        processing.set(false)
                    }
                }
            }
        }
    }

    override fun onAudioFrame(samples: FloatArray, sampleRate: Int) {
        if (closed.get() || sampleRate != SAMPLE_RATE || samples.isEmpty()) return

        // If native VAD fails, do not repeatedly enter it. Let an in-flight
        // transcription finish, then use the same shared mic stream with the
        // bounded energy/silence segmenter for later commands.
        if (fallbackMode.get()) {
            if (!commandActive.get()) fallbackTranscriber.onAudioFrame(samples, sampleRate)
            return
        }

        // The coordinator starts delivering command frames only after a wake.
        // This flag makes completion idempotent across VAD timeout/error races
        // and allows the same transcriber instance to handle the next wake.
        if (commandActive.compareAndSet(false, true)) {
            elapsedSamples.set(0L)
            timeoutSignalled.set(false)
        }
        if (processing.get()) return

        val elapsed = elapsedSamples.addAndGet(samples.size.toLong())
        if (elapsed >= MAX_COMMAND_CAPTURE_SAMPLES && !processing.get() &&
            timeoutSignalled.compareAndSet(false, true)
        ) {
            // A wake phrase with no follow-up speech must not leave the coordinator
            // waiting forever. Clear stale frames before KWS is re-armed.
            vad.resetAndResume()
            completeCommand()
            return
        }
        vad.onAudioFrame(samples, sampleRate)
    }

    private fun completeCommand() {
        if (!commandActive.compareAndSet(true, false)) return
        elapsedSamples.set(0L)
        timeoutSignalled.set(false)
        onCommandComplete()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            vad.close()
            fallbackTranscriber.close()
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MIN_SEGMENT_SAMPLES = 8_000 // Reject segments shorter than 500 ms.
        private const val MAX_COMMAND_CAPTURE_SECONDS = 20L
        private const val MAX_COMMAND_CAPTURE_SAMPLES = SAMPLE_RATE * MAX_COMMAND_CAPTURE_SECONDS
    }
}

/** Service lifecycle bridge: only the foreground service owns the mic; runtime supplies processors. */
fun interface AudioIntelligenceSessionFactory {
    suspend fun create(context: Context, scope: CoroutineScope): Closeable?
}

object AudioIntelligenceServiceBridge {
    @Volatile
    var factory: AudioIntelligenceSessionFactory? = null
}

/** Creates the local wake/ASR pipeline only after the owner has installed verified assets. */
class DeadshotAudioSessionFactory(
    private val installer: AudioModelPackInstaller,
    private val asr: OfflineAsrRuntime,
    private val brain: DeadshotBrain,
) : AudioIntelligenceSessionFactory {
    override suspend fun create(context: Context, scope: CoroutineScope): Closeable? {
        // All voice model weights are bundled in the APK. First activation copies
        // them into app-private storage and verifies the pinned hashes; it does not
        // prompt the owner for a separate audio-model download.
        if (!asr.verifyInstalled()) {
            asr.installBundledModel()
        }
        val wakeModel = installer.installedWakeWordModelOrNull()
            ?: installer.installWakeWordPack()
        val sileroModel = installer.installedSileroVadModelOrNull() ?: try {
            installer.installSileroVadPack()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The bounded shared-stream energy segmenter remains available when
            // the optional Silero pack cannot be installed or verified.
            null
        }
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
                if (!DeadshotAccessibilityService.isConnected(context)) {
                    "Phone Control is not connected. Enable DEADSHOT AI Phone Control in Android Accessibility Settings, then try again."
                } else if (deviceCommand == DeviceOwnerCommand.INSPECT_SCREEN) {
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
                } else {
                    val action = when (deviceCommand) {
                        DeviceOwnerCommand.BACK -> AccessibilityDiagnosticAction.BACK
                        DeviceOwnerCommand.HOME -> AccessibilityDiagnosticAction.HOME
                        DeviceOwnerCommand.RECENTS -> AccessibilityDiagnosticAction.RECENTS
                        DeviceOwnerCommand.NOTIFICATIONS -> AccessibilityDiagnosticAction.NOTIFICATIONS
                        DeviceOwnerCommand.QUICK_SETTINGS -> AccessibilityDiagnosticAction.QUICK_SETTINGS
                        DeviceOwnerCommand.INSPECT_SCREEN -> error("Screen inspection is handled separately.")
                    }
                    if (DeadshotAccessibilityService.performDiagnosticAction(context, action)) {
                        "Done. Android accepted the ${deviceCommand.name.lowercase().replace('_', ' ')} command."
                    } else {
                        "Android did not accept that phone-control action. Check the Accessibility service status and try again."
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
        val sileroTranscriber = sileroModel?.let { model ->
            try {
                SileroVadCommandTranscriber(
                    modelPath = model.modelFile.absolutePath,
                    asr = asr,
                    scope = scope,
                    onTranscript = onTranscript,
                    onError = onError,
                    onCommandComplete = onCommandComplete,
                )
            } catch (error: Exception) {
                AudioUiStateStore.error(
                    "Silero VAD could not initialize; using the bounded energy fallback. " +
                        (error.message ?: error.javaClass.simpleName)
                )
                null
            }
        }
        val commandTranscriber: AudioFrameProcessor = sileroTranscriber
            ?: SharedStreamCommandTranscriber(
                asr = asr,
                scope = scope,
                onTranscript = onTranscript,
                onError = onError,
                onCommandComplete = onCommandComplete,
            )
        val wakeProcessor = try {
            SherpaWakeWordProcessor(
                modelConfig = wakeModel.config,
                keywordsFile = wakeModel.keywordsFile.absolutePath,
                onWakeWord = { phrase -> coordinator.onWakeWordDetected(phrase) },
                onProcessingError = { error ->
                    AudioUiStateStore.error(
                        "Wake Word recognition stopped after a native runtime error: " +
                            (error.message ?: error.javaClass.simpleName) +
                            ". Stop and restart Always-Ready listening after checking the audio model installation."
                    )
                },
            )
        } catch (error: Exception) {
            commandTranscriber.close()
            environmentProcessor?.close()
            throw IllegalStateException(
                "The verified Deadshot Wake Word model could not initialize: " +
                    (error.message ?: error.javaClass.simpleName),
                error
            )
        }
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
