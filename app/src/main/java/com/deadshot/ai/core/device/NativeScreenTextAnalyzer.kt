package com.deadshot.ai.core.device

import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Uses Android-native screen capture, ML Kit on-device OCR and the foreground
 * Accessibility tree. Only extracted text is returned to the language model.
 */
object NativeScreenTextAnalyzer {
    private const val MAX_JPEG_BYTES = 2 * 1024 * 1024
    private const val OCR_TIMEOUT_MS = 20_000L

    suspend fun readScreenText(jpegBytes: ByteArray, accessibilitySnapshot: String?): String =
        withContext(Dispatchers.Default) {
            require(jpegBytes.isNotEmpty() && jpegBytes.size <= MAX_JPEG_BYTES) {
                "Captured screen image is empty or exceeds the 2 MiB safety limit."
            }
            val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: throw IOException("Android could not decode the captured screen frame.")
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val task = try {
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
            } catch (error: Exception) {
                recognizer.close()
                bitmap.recycle()
                throw error
            }
            val resourcesReleased = java.util.concurrent.atomic.AtomicBoolean(false)
            // A timed-out coroutine does not cancel ML Kit's task. Keep the bitmap
            // alive until that task completes, then release both resources exactly once.
            task.addOnCompleteListener {
                if (resourcesReleased.compareAndSet(false, true)) {
                    recognizer.close()
                    bitmap.recycle()
                }
            }
            val ocrText = try {
                withTimeout(OCR_TIMEOUT_MS) { task.awaitText() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Accessibility text can still be useful when Google Play Services
                // has not downloaded the optional OCR model yet.
                ""
            }

            // Captured alongside the JPEG while the target app was foregrounded.
            // Never inspect the tree after DEADSHOT resumes: that would read the wrong window.
            val combined = ScreenTextContextBuilder.build(accessibilitySnapshot, ocrText)
            if (combined.isBlank()) {
                throw IOException(
                    "No readable screen text was found. Enable DEADSHOT Accessibility for this app, " +
                        "or connect briefly so Google Play Services can download the OCR model. " +
                        "Bengali script OCR is not provided by this ML Kit recognizer."
                )
            }
            combined
        }

    private suspend fun Task<Text>.awaitText(): String =
        suspendCancellableCoroutine { continuation ->
            addOnCompleteListener { completed ->
                if (!continuation.isActive) return@addOnCompleteListener
                if (completed.isSuccessful) {
                    continuation.resume(completed.result?.text.orEmpty())
                } else {
                    continuation.resumeWithException(
                        completed.exception ?: IOException("On-device text recognition failed.")
                    )
                }
            }
        }
}
