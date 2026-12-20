package com.deadshot.ai.core.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.PowerManager
import java.util.concurrent.atomic.AtomicBoolean
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Validate all owner/OS/engine preconditions before opening the microphone.
 * Kept free of Android APIs so CI can simulate denied permission, owner opt-out,
 * missing runtime wiring, and an unavailable local Master Brain.
 */
internal fun validateAudioCaptureStart(
    ownerConsentEnabled: Boolean,
    microphonePermissionGranted: Boolean,
    factory: AudioIntelligenceSessionFactory?
) {
    check(ownerConsentEnabled) {
        "Always-Ready microphone listening is disabled by the owner. Enable it explicitly in Security settings."
    }
    check(microphonePermissionGranted) {
        "Microphone permission is not granted. Enable RECORD_AUDIO in Android Settings before starting DEADSHOT listening."
    }
    val readyFactory = factory ?: throw IllegalStateException(
        "The DEADSHOT Audio Intelligence engine is not initialized. Open the app and load the Master Brain before enabling listening."
    )
    readyFactory.validateBeforeCapture()
}

/**
 * Owner-started shared microphone capture.
 *
 * This service only captures short PCM frames and fans them out to local processors.
 * It does not upload or persist raw audio. KWS/tagging processors are attached separately.
 */
class DeadshotAudioCaptureService : Service() {
    private val running = AtomicBoolean(false)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var intelligenceSession: Closeable? = null
    private val sessionAttachStarted = AtomicBoolean(false)
    val isActive: Boolean get() = running.get()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var captureThread: Thread? = null
    @Volatile private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Notification and in-app stop both revoke the persisted owner opt-in.
            getSharedPreferences("deadshot_voice_preferences", Context.MODE_PRIVATE)
                .edit().putBoolean("always_ready_voice_enabled", false).apply()
            stopCapture()
            AudioUiStateStore.idle("Microphone listening stopped by owner.")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            validateAudioCaptureStart(
                ownerConsentEnabled = getSharedPreferences("deadshot_voice_preferences", Context.MODE_PRIVATE)
                    .getBoolean("always_ready_voice_enabled", false),
                microphonePermissionGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED,
                factory = AudioIntelligenceServiceBridge.factory
            )
        } catch (error: Exception) {
            failService(error.message ?: "Voice capture preflight failed. Microphone was not started.")
            return START_NOT_STICKY
        }
        try {
            startMicrophoneForeground()
            acquireCpuWakeLock()
            startCapture()
            if (running.get()) attachIntelligenceSession()
        } catch (error: Exception) {
            failService("Android could not start the microphone foreground service: ${error.message ?: error.javaClass.simpleName}")
            return START_NOT_STICKY
        }
        return if (running.get()) START_STICKY else START_NOT_STICKY
    }

    private fun failService(message: String) {
        // A failed intelligence pipeline must not leave a microphone-only service running.
        stopCapture()
        AudioUiStateStore.error(message)
        stopSelf()
    }

    private fun startMicrophoneForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "DEADSHOT listening", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = Intent(this, DeadshotAudioCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val stopPendingIntent = PendingIntent.getService(
            this,
            NOTIFICATION_ID,
            stopIntent,
            stopFlags
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DEADSHOT Audio is active")
            .setContentText("Local wake listening is active. Use Stop listening to revoke microphone access.")
            .addAction(android.R.drawable.ic_media_pause, "Stop listening", stopPendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Keep the CPU awake only while the owner-enabled foreground microphone service
     * is active. This is required for local wake-word detection with the screen off.
     */
    @Synchronized private fun acquireCpuWakeLock() {
        if (cpuWakeLock?.isHeld == true) return
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        cpuWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:DeadshotWakeWord"
        ).apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    @Synchronized private fun releaseCpuWakeLock() {
        val active = cpuWakeLock
        cpuWakeLock = null
        if (active?.isHeld == true) {
            runCatching { active.release() }
        }
    }

    private fun attachIntelligenceSession() {
        if (!sessionAttachStarted.compareAndSet(false, true)) return
        serviceScope.launch {
            try {
                val factory = AudioIntelligenceServiceBridge.factory
                    ?: throw IllegalStateException("The local Audio Intelligence factory is not initialized.")
                val session = factory.create(applicationContext, serviceScope)
                if (!running.get()) {
                    session?.close()
                } else {
                    val readySession = session ?: throw IllegalStateException(
                        "Verified DEADSHOT Wake Word, Whisper Tiny and Silero VAD assets are unavailable."
                    )
                    intelligenceSession?.close()
                    intelligenceSession = readySession
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                sessionAttachStarted.set(false)
                withContext(Dispatchers.Main.immediate) {
                    if (running.get()) {
                        failService("Audio intelligence could not start; microphone capture was stopped: ${error.message ?: "unknown error"}")
                    }
                }
            }
        }
    }

    @Synchronized private fun startCapture() {
        if (!running.compareAndSet(false, true)) return
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) {
            failService("Android AudioRecord does not support the required 16 kHz mono microphone format.")
            return
        }
        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes * 2, FRAME_SAMPLES * 4)
            )
        } catch (error: Exception) {
            failService("Could not initialize Android AudioRecord: ${error.message ?: error.javaClass.simpleName}")
            return
        }
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            failService("Android AudioRecord initialization failed. Check microphone permission and audio focus.")
            return
        }
        recorder = audioRecord
        captureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val pcm = ShortArray(FRAME_SAMPLES)
            var captureErrorReported = false
            try {
                audioRecord.startRecording()
                check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Android did not enter the recording state."
                }
                AudioCaptureController.markActive(true)
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    val count = audioRecord.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (count > 0) {
                        val frame = FloatArray(count) { pcm[it] / 32768.0f }
                        AudioFrameBus.publish(frame, SAMPLE_RATE)
                    } else if (count < 0) {
                        break
                    }
                }
            } catch (error: Exception) {
                // Permission can be revoked or Android can invalidate the recorder mid-session.
                if (running.get()) {
                    captureErrorReported = true
                    AudioUiStateStore.error(
                        "Microphone capture stopped: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
            } finally {
                AudioCaptureController.markActive(false)
                val endedUnexpectedly = running.getAndSet(false)
                runCatching { audioRecord.stop() }
                audioRecord.release()
                if (recorder === audioRecord) recorder = null
                releaseCpuWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (endedUnexpectedly && !captureErrorReported) {
                    AudioUiStateStore.error("Microphone capture ended unexpectedly. Start listening again when ready.")
                }
                stopSelf()
            }
        }, "Deadshot-AudioCapture").apply { start() }
    }

    @Synchronized private fun stopCapture() {
        AudioCaptureController.markActive(false)
        running.set(false)
        captureThread?.interrupt()
        captureThread = null
        recorder?.let { runCatching { it.stop() } }
        recorder = null
        releaseCpuWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopCapture()
        intelligenceSession?.close()
        intelligenceSession = null
        sessionAttachStarted.set(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.deadshot.ai.audio.START"
        const val ACTION_STOP = "com.deadshot.ai.audio.STOP"
        private const val CHANNEL_ID = "deadshot_audio_capture"
        private const val NOTIFICATION_ID = 4107
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 1_600 // 100 ms
    }
}
