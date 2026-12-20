package com.deadshot.ai

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadshot.ai.core.brain.DataSensitivity
import com.deadshot.ai.core.brain.ModelImage
import com.deadshot.ai.core.brain.ModelRequest
import com.deadshot.ai.core.brain.ProviderMode
import com.deadshot.ai.core.device.OneShotScreenCaptureService
import com.deadshot.ai.core.device.OneShotScreenCaptureSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Owner-consented one-frame preview; analysis is restricted to the local Master Brain. */
@Composable
internal fun OneShotScreenVisionCard(runtime: DeadshotRuntime, onProviderSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projectionManager = remember(context) {
        requireNotNull(context.getSystemService(MediaProjectionManager::class.java))
    }
    var capturedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var captureBusy by remember { mutableStateOf(false) }
    var analysisBusy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    val qwenModelInstalled = runtime.localModel.isQwen35Installed
    val projectorInstalled = runtime.localModel.isQwen35VisionInstalled

    val captureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            capturedBytes?.fill(0)
            capturedBytes = null
            captureBusy = true
            status = "Android approved capture. Switch to the target app; one frame is captured after a 5-second countdown."
            val intent = Intent(context, OneShotScreenCaptureService::class.java).apply {
                action = OneShotScreenCaptureService.ACTION_CAPTURE
                putExtra(OneShotScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(OneShotScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            runCatching { context.startForegroundService(intent) }.onFailure { error ->
                captureBusy = false
                status = "Could not start one-shot capture: " + (error.message ?: "service unavailable")
            }
        } else {
            captureBusy = false
            status = "Screen capture cancelled. No image was captured."
        }
    }

    DisposableEffect(context) {
        OneShotScreenCaptureSession.onResult = { result ->
            Handler(Looper.getMainLooper()).post {
                captureBusy = false
                result.fold(
                    onSuccess = { bytes ->
                        capturedBytes?.fill(0)
                        capturedBytes = bytes
                        status = "One frame captured. It remains in memory until discarded or explicitly sent."
                    },
                    onFailure = { error -> status = "Capture failed: " + (error.message ?: "unknown error") }
                )
            }
        }
        onDispose {
            OneShotScreenCaptureSession.onResult = null
            runCatching { context.stopService(Intent(context, OneShotScreenCaptureService::class.java)) }
            capturedBytes?.fill(0)
            capturedBytes = null
        }
    }

    val preview: Bitmap? = remember(capturedBytes) {
        capturedBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }
    DisposableEffect(preview) {
        onDispose { preview?.recycle() }
    }

    // Vision is lazily initialized inside the local provider on the first image request.
    // Gate on verified availability plus the loaded text Master Brain, not prior initialization.
    val localVisionReady = runtime.localModel.isQwen35Loaded && runtime.localModel.isQwen35VisionInstalled

    fun analyzeCapturedImage() {
        val bytes = capturedBytes?.copyOf()
        if (bytes == null) {
            status = "Capture a fresh screen frame first."
            return
        }
        val providerLabel = "LOCAL QWEN"
        analysisBusy = true
        status = "Analyzing this image locally with Qwen3.5. The screenshot stays on this device."
        scope.launch {
            val result = try {
                runtime.brain.generate(
                    ModelRequest(
                        prompt = "Analyze this owner-approved Android screen capture. Describe only what is visible and explain likely next steps. Do not reproduce passwords, one-time codes, payment details, private identifiers or other secrets; warn if sensitive content is visible. Clearly state uncertainty.",
                        sensitivity = DataSensitivity.PERSONAL,
                        image = ModelImage("image/jpeg", bytes),
                        providerMode = ProviderMode.LOCAL_ONLY
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            } finally {
                // Wipe both the request copy and the preview buffer even when the UI scope is cancelled.
                bytes.fill(0)
                capturedBytes?.fill(0)
                capturedBytes = null
                analysisBusy = false
            }
            status = result.fold(
                onSuccess = { "$providerLabel SCREEN ANALYSIS\n" + it.text },
                onFailure = { "$providerLabel SCREEN ANALYSIS FAILED\n" + (it.message ?: "No permitted image-capable provider.") }
            )
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF17191F)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("ONE-TIME VISUAL SCREEN INSPECTION", color = Color(0xFFD6D9E0), fontSize = 11.sp)
            Text(
                "Every capture requires Android's system consent. Exactly one frame is captured; no continuous recording, background capture or automatic upload.",
                color = Color(0xFF9DA3AE), fontSize = 10.sp
            )
            Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = !captureBusy && !analysisBusy,
                onClick = {
                    status = "Waiting for Android screen-capture permission…"
                    runCatching { captureLauncher.launch(projectionManager.createScreenCaptureIntent()) }
                        .onFailure { error -> status = "Could not request capture: " + (error.message ?: "permission unavailable") }
                }
            ) { Text(if (captureBusy) "CAPTURING ONE FRAME…" else "CAPTURE SCREEN ONCE") }

            if (preview != null) {
                Image(
                    bitmap = preview.asImageBitmap(),
                    contentDescription = "Owner-approved one-time screen preview",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentScale = ContentScale.Fit
                )
                Text("Preview only. This image has not been uploaded.", color = Color(0xFF8ED6B1), fontSize = 10.sp)
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !analysisBusy && localVisionReady,
                    onClick = { analyzeCapturedImage() }
                ) { Text(if (analysisBusy) "ANALYZING…" else "ANALYZE LOCALLY WITH QWEN") }

                } else if (projectorInstalled && !localVisionReady) {
                    Text(
                        "Qwen vision component is installed and hash-verified. Load the text Master Brain first; the vision projector is initialized only when you request an image analysis.",
                        color = Color(0xFF8ED6B1), fontSize = 10.sp
                    )
                } else if (!qwenModelInstalled) {
                    Text(
                        "Qwen Vision projector is bundled in the APK. Install the Qwen text Master Brain from Security → Local Model Core; no separate vision download or cloud provider is needed.",
                        color = Color(0xFFFFC66D), fontSize = 10.sp
                    )
                }

                if (!localVisionReady) {
                    Text(
                        "Local image analysis needs the verified Master Brain + vision bundle. The projector stays out of RAM until you request an image analysis.",
                        color = Color(0xFFFFC66D), fontSize = 10.sp
                    )
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !analysisBusy,
                    onClick = {
                        capturedBytes?.fill(0)
                        capturedBytes = null
                        status = "Capture discarded locally. Nothing was uploaded."
                    }
                ) { Text("DISCARD CAPTURE") }
            if (status.isNotBlank()) Text(status, color = Color(0xFF9DA3AE), fontSize = 10.sp)
            Text(
                "Screen analysis stays on the device. Avoid capturing passwords, OTPs or banking/payment details; the local model may still show sensitive text in its response.",
                color = Color(0xFF9DA3AE), fontSize = 9.sp
            )
        }
    }
}
