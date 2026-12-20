package com.deadshot.ai.core.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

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
    @Volatile private var recorderLease: AudioRecordOwnership.Lease? = null
    @Volatile private var captureThread: Thread? = null
    @Volatile private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            AudioUiStateStore.idle("Microphone listening stopped by owner.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            failService("Microphone permission is not granted. Enable RECORD_AUDIO in Android Settings before starting DEADSHOT listening.")
            return START_NOT_STICKY
        }
        try {
            startMicrophoneForeground()
            acquireCpuWakeLock()
            startCapture()
            if (running.get()) attachIntelligenceSession()
        } catch (error: Exception) {
            failService("Android could not start the microphone foreground service: ${error.message ?: error.javaClass.simpleName}")
        }
        return START_STICKY
    }

    private fun failService(message: String) {
        running.set(false)
        AudioCaptureController.markActive(false)
        releaseCpuWakeLock()
        releaseRecorderLease()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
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
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DEADSHOT Audio is active")
            .setContentText("Local DEADSHOT wake listening remains active while the screen is off. Tap Stop in the app to disable it.")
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

    @Synchronized private fun releaseRecorderLease(expected: AudioRecordOwnership.Lease? = null) {
        // A live capture thread owns the recorder until its finally block releases it.
        // Never free that lease merely because a rapid Stop/Start tried to reacquire.
        if (captureThread != null) return
        val unownedRecorder = recorder
        recorder = null
        if (unownedRecorder != null) {
            runCatching { unownedRecorder.stop() }
            runCatching { unownedRecorder.release() }
        }
        val active = recorderLease ?: return
        if (expected != null && active !== expected) return
        recorderLease = null
        runCatching { active.close() }
    }

    @Synchronized private fun releaseCaptureResources(
        audioRecord: AudioRecord,
        lease: AudioRecordOwnership.Lease,
    ) {
        runCatching { audioRecord.stop() }
        runCatching { audioRecord.release() }
        if (recorder === audioRecord) recorder = null
        if (captureThread === Thread.currentThread()) captureThread = null
        releaseRecorderLease(lease)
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
                val session = AudioIntelligenceServiceBridge.factory?.create(applicationContext, serviceScope)
                if (!running.get()) {
                    session?.close()
                } else if (session == null) {
                    sessionAttachStarted.set(false)
                    AudioUiStateStore.idle("Microphone is active, but verified Wake Word + Whisper model packs are not both installed.")
                } else {
                    intelligenceSession?.close()
                    intelligenceSession = session
                }
            } catch (error: Throwable) {
                sessionAttachStarted.set(false)
                AudioUiStateStore.error("Audio intelligence could not start: ${error.message ?: "unknown error"}")
            }
        }
    }

    @Synchronized private fun startCapture() {
        // Re-check at the point of use: permission may have been revoked after
        // onStartCommand's earlier check. Android 11 can also revoke it while
        // the service is alive, so the capture thread checks again before reads.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            failService("Microphone permission was revoked before AudioRecord initialization.")
            return
        }
        if (!running.compareAndSet(false, true)) return
        val lease = try {
            AudioRecordOwnership.acquire("always-ready-foreground-service")
        } catch (error: IllegalStateException) {
            failService(error.message ?: "Another DEADSHOT session already owns the microphone.")
            return
        }
        recorderLease = lease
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
        val captureWorker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val pcm = ShortArray(FRAME_SAMPLES)
            var captureErrorReported = false
            try {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    throw SecurityException("Microphone permission was revoked before recording started.")
                }
                audioRecord.startRecording()
                check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Android did not enter the recording state."
                }
                AudioCaptureController.markActive(true)
                while (running.get() && !Thread.currentThread().isInterrupted) {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        throw SecurityException("Microphone permission was revoked during capture.")
                    }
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
                releaseCaptureResources(audioRecord, lease)
                releaseCpuWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (endedUnexpectedly && !captureErrorReported) {
                    AudioUiStateStore.error("Microphone capture ended unexpectedly. Start listening again when ready.")
                }
                stopSelf()
            }
        }, "Deadshot-AudioCapture")
        captureThread = captureWorker
        try {
            captureWorker.start()
        } catch (error: Exception) {
            captureThread = null
            failService("Could not start the microphone capture thread: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    @Synchronized private fun stopCapture() {
        AudioCaptureController.markActive(false)
        running.set(false)
        val activeCaptureThread = captureThread
        activeCaptureThread?.interrupt()
        recorder?.let { runCatching { it.stop() } }
        // The capture thread releases the lease only after AudioRecord is released.
        // If no worker owns the recorder, this method releases the unused allocation.
        if (activeCaptureThread == null) releaseRecorderLease()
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
