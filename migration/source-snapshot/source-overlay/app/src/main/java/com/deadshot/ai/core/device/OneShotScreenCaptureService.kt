package com.deadshot.ai.core.device

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * Captures exactly one owner-approved screen frame. The MediaProjection token
 * is consumed once, the JPEG stays in memory, and no capture is persisted.
 */
data class OneShotScreenCaptureResult(
    val jpegBytes: ByteArray,
    val accessibilityText: String?
)

/** In-memory callback for one owner-consented screen frame and matching text snapshot. */
object OneShotScreenCaptureSession {
    @Volatile
    var onResult: ((Result<OneShotScreenCaptureResult>) -> Unit)? = null

    internal fun publish(result: Result<OneShotScreenCaptureResult>) {
        val listener = onResult
        if (listener == null) {
            result.getOrNull()?.jpegBytes?.fill(0)
            return
        }
        runCatching { listener(result) }.onFailure {
            result.getOrNull()?.jpegBytes?.fill(0)
        }
    }
}

class OneShotScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var timeout: Runnable? = null
    private var foregroundStarted = false
    private val resultDelivered = AtomicBoolean(false)
    private val resourcesReleased = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_CAPTURE || projection != null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        try {
            createNotificationChannel()
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("DEADSHOT one-time screen preview")
                .setContentText("Switch to the app you want inspected. One frame captures in 5 seconds.")
                .setOngoing(true)
                .build()
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
            foregroundStarted = true

            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
            val resultData = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA) as? Intent
            }
            require(resultCode == android.app.Activity.RESULT_OK && resultData != null) {
                "Android did not return a valid screen-capture permission token."
            }
            beginOneFrameCapture(resultCode, resultData)
        } catch (error: Exception) {
            finish(Result.failure(error))
        }
        return START_NOT_STICKY
    }

    private fun beginOneFrameCapture(resultCode: Int, resultData: Intent) {
        val manager = requireNotNull(getSystemService(MediaProjectionManager::class.java))
        val activeProjection = manager.getMediaProjection(resultCode, resultData)
            ?: throw IOException("Android did not provide a MediaProjection session.")
        projection = activeProjection

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager)
            .defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels.coerceIn(1, 4_096)
        val height = metrics.heightPixels.coerceIn(1, 4_096)
        val densityDpi = metrics.densityDpi.coerceAtLeast(1)
        require(width.toLong() * height.toLong() <= MAX_CAPTURE_PIXELS) {
            "Screen dimensions exceed the one-shot capture safety limit."
        }

        val thread = HandlerThread("DEADSHOT-OneShotCapture")
        thread.start()
        captureThread = thread
        val worker = Handler(thread.looper)
        captureHandler = worker

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (!resultDelivered.get()) {
                    finish(Result.failure(IOException("Android stopped the screen-capture session.")))
                }
            }
        }
        projectionCallback = callback
        activeProjection.registerCallback(callback, worker)

        val timeoutTask = Runnable {
            finish(Result.failure(IOException("No screen frame arrived before the capture timeout.")))
        }
        timeout = timeoutTask
        worker.postDelayed(timeoutTask, CAPTURE_TIMEOUT_MS)

        reader.setOnImageAvailableListener({ source ->
            if (resultDelivered.get()) return@setOnImageAvailableListener
            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
            val result = try {
                Result.success(image.toBoundedJpeg())
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                image.close()
            }
            // Release ImageReader only after the acquired Image has been closed.
            finish(result)
        }, worker)

        // Give the owner time to switch away from DEADSHOT to the screen they
        // actually want inspected. Only the first frame is consumed.
        worker.postDelayed({
            if (!resultDelivered.get()) {
                val createdDisplay = activeProjection.createVirtualDisplay(
                    "DEADSHOT-OneShotScreen",
                    width,
                    height,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    worker
                )
                if (createdDisplay == null) {
                    finish(Result.failure(IOException("Android could not create the one-shot screen surface.")))
                } else {
                    virtualDisplay = createdDisplay
                }
            }
        }, CAPTURE_DELAY_MS)
    }

    private fun Image.toBoundedJpeg(): ByteArray {
        val plane = planes.firstOrNull() ?: throw IOException("Captured frame has no pixel plane.")
        val pixelStride = plane.pixelStride
        require(pixelStride > 0 && plane.rowStride >= width * pixelStride) {
            "Captured frame has an invalid pixel layout."
        }
        val paddedWidth = plane.rowStride / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = if (paddedWidth == width) padded else Bitmap.createBitmap(padded, 0, 0, width, height)
        if (cropped !== padded) padded.recycle()

        val longestSide = max(width, height)
        val scale = min(1f, MAX_IMAGE_SIDE.toFloat() / longestSide.toFloat())
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                cropped,
                max(1, (width * scale).toInt()),
                max(1, (height * scale).toInt()),
                true
            )
        } else cropped
        if (scaled !== cropped) cropped.recycle()

        try {
            for (quality in JPEG_QUALITIES) {
                val output = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
                val bytes = output.toByteArray()
                if (bytes.isNotEmpty() && bytes.size <= MAX_JPEG_BYTES) return bytes
            }
        } finally {
            scaled.recycle()
        }
        throw IOException("Captured screen could not be compressed below the image safety limit.")
    }

    private fun finish(result: Result<ByteArray>) {
        if (!resultDelivered.compareAndSet(false, true)) {
            result.getOrNull()?.fill(0)
            return
        }
        Handler(mainLooper).post {
            val captured = result.map { bytes ->
                val accessibleText = runCatching {
                    DeadshotAccessibilityService.inspectVisibleScreenText(applicationContext)
                }.getOrNull()
                OneShotScreenCaptureResult(bytes, accessibleText)
            }
            OneShotScreenCaptureSession.publish(captured)
            releaseCaptureResources()
            if (foregroundStarted) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                foregroundStarted = false
            }
            stopSelf()
        }
    }

    private fun releaseCaptureResources() {
        if (!resourcesReleased.compareAndSet(false, true)) return
        timeout?.let { task -> captureHandler?.removeCallbacks(task) }
        timeout = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        val active = projection
        val callback = projectionCallback
        if (active != null && callback != null) {
            runCatching { active.unregisterCallback(callback) }
        }
        projectionCallback = null
        projection = null
        runCatching { active?.stop() }
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "One-time screen capture",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Visible system notification while DEADSHOT captures one owner-approved frame."
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        releaseCaptureResources()
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_CAPTURE = "com.deadshot.ai.action.CAPTURE_ONE_SCREEN_FRAME"
        const val EXTRA_RESULT_CODE = "com.deadshot.ai.extra.SCREEN_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "com.deadshot.ai.extra.SCREEN_RESULT_DATA"

        private const val CHANNEL_ID = "deadshot-one-shot-screen"
        private const val NOTIFICATION_ID = 7412
        private const val CAPTURE_DELAY_MS = 5_000L
        private const val CAPTURE_TIMEOUT_MS = 15_000L
        private const val MAX_CAPTURE_PIXELS = 8_000_000L
        private const val MAX_IMAGE_SIDE = 1_280
        private const val MAX_JPEG_BYTES = 2 * 1024 * 1024
        private val JPEG_QUALITIES = intArrayOf(82, 72, 62, 52)
    }
}
