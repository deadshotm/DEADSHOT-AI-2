package com.deadshot.ai

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deadshot.ai.core.audio.AudioUiMode
import com.deadshot.ai.core.audio.AudioUiStateStore
import kotlinx.coroutines.delay

private val HomeInk = Color(0xFF020817)
private val HomeText = Color(0xFFF0F7FF)
private val HomeMuted = Color(0xFFB5CBE8)
private val HomeCyan = Color(0xFF45D9FF)
private val HomeBlue = Color(0xFF276BFF)
private val HomeViolet = Color(0xFFAB5CFF)
private val HomePanel = Color(0xB9091830)

/** Lightweight press feedback shared by the Home controls and tappable Orb. */
@Composable
internal fun Modifier.deadshotPressFeedback(onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.965f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "deadshot-press-feedback"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}

/** Lightweight cinematic background matching the user's latest Home reference. */
@Composable
private fun DeadshotHomeBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFF010615),
                0.50f to Color(0xFF061A3C),
                1f to Color(0xFF020713),
                endY = h
            )
        )
        // Full moon and atmospheric halo.
        val moon = Offset(w * 0.50f, h * 0.245f)
        val moonRadius = minOf(w * 0.34f, h * 0.185f)
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xAA69BFFF), Color(0x553C82FF), Color.Transparent),
                moon, moonRadius * 1.55f
            ),
            moonRadius * 1.55f, moon
        )
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFB6E9FF), Color(0xFF367ED5), Color(0xFF0A1E49)),
                Offset(moon.x - moonRadius * 0.18f, moon.y - moonRadius * 0.20f),
                moonRadius
            ),
            moonRadius, moon
        )
        drawCircle(Color(0xFF8DDFFF).copy(alpha = 0.78f), moonRadius, moon, style = Stroke(1.1.dp.toPx()))

        // Stars and energy sparks.
        for (i in 0..78) {
            val x = ((i * 83) % 997) / 997f * w
            val y = ((i * 151 + 19) % 991) / 991f * h * 0.70f
            drawCircle(
                (if (i % 4 == 0) HomeViolet else HomeCyan).copy(alpha = if (i % 7 == 0) 0.72f else 0.27f),
                radius = (if (i % 9 == 0) 1.5f else 0.7f) * density,
                center = Offset(x, y)
            )
        }

        // Hooded sentinel silhouette in the upper half, kept dark so the title and controls remain legible.
        val hood = Path().apply {
            moveTo(w * 0.365f, h * 0.37f)
            cubicTo(w * 0.35f, h * 0.20f, w * 0.425f, h * 0.105f, w * 0.50f, h * 0.10f)
            cubicTo(w * 0.60f, h * 0.105f, w * 0.66f, h * 0.23f, w * 0.64f, h * 0.39f)
            lineTo(w * 0.74f, h * 0.63f)
            cubicTo(w * 0.62f, h * 0.69f, w * 0.38f, h * 0.69f, w * 0.25f, h * 0.63f)
            lineTo(w * 0.365f, h * 0.37f)
            close()
        }
        drawPath(hood, Brush.verticalGradient(listOf(Color(0xFF14284B), Color(0xFF030A1A)), h * 0.12f, h * 0.70f))
        val face = Path().apply {
            moveTo(w * 0.43f, h * 0.28f)
            lineTo(w * 0.50f, h * 0.205f)
            lineTo(w * 0.57f, h * 0.28f)
            lineTo(w * 0.545f, h * 0.405f)
            lineTo(w * 0.50f, h * 0.445f)
            lineTo(w * 0.455f, h * 0.405f)
            close()
        }
        drawPath(face, Color(0xFF010612))
        drawLine(HomeCyan.copy(alpha = 0.72f), Offset(w * 0.462f, h * 0.343f), Offset(w * 0.490f, h * 0.351f), 2.dp.toPx())
        drawLine(HomeCyan.copy(alpha = 0.72f), Offset(w * 0.510f, h * 0.351f), Offset(w * 0.538f, h * 0.343f), 2.dp.toPx())

        // Futuristic city silhouettes and illuminated windows on both sides.
        val towers = listOf(
            Triple(0.015f, 0.105f, 0.37f), Triple(0.095f, 0.065f, 0.43f), Triple(0.17f, 0.075f, 0.49f),
            Triple(0.235f, 0.045f, 0.55f), Triple(0.715f, 0.050f, 0.53f), Triple(0.775f, 0.075f, 0.45f),
            Triple(0.86f, 0.060f, 0.39f), Triple(0.925f, 0.065f, 0.34f)
        )
        towers.forEachIndexed { index, tower ->
            val x = w * tower.first
            val width = w * tower.second
            val top = h * tower.third
            val bottom = h * 0.89f
            val building = Path().apply {
                moveTo(x, bottom); lineTo(x, top + h * 0.035f)
                lineTo(x + width * 0.46f, top); lineTo(x + width, top + h * 0.025f)
                lineTo(x + width, bottom); close()
            }
            drawPath(building, Brush.verticalGradient(listOf(Color(0xFF14345F), Color(0xFF030B1D)), top, bottom))
            for (row in 0..6) {
                val y = top + h * (0.075f + row * 0.060f)
                if (y < bottom) drawLine(
                    if (index % 2 == 0) HomeCyan.copy(alpha = 0.35f) else HomeViolet.copy(alpha = 0.35f),
                    Offset(x + width * 0.18f, y), Offset(x + width * 0.82f, y), 0.75.dp.toPx()
                )
            }
        }

        // Circular holographic plinth below the Orb.
        drawOval(HomeBlue.copy(alpha = 0.47f), Offset(w * 0.12f, h * 0.795f), Size(w * 0.76f, h * 0.10f), style = Stroke(2.0.dp.toPx()))
        drawOval(HomeViolet.copy(alpha = 0.45f), Offset(w * 0.19f, h * 0.815f), Size(w * 0.62f, h * 0.073f), style = Stroke(1.3.dp.toPx()))
        drawOval(Color(0xFF07172F), Offset(w * 0.24f, h * 0.83f), Size(w * 0.52f, h * 0.065f))
        drawOval(HomeCyan.copy(alpha = 0.60f), Offset(w * 0.30f, h * 0.848f), Size(w * 0.40f, h * 0.025f), style = Stroke(1.4.dp.toPx()))
        drawLine(HomeCyan.copy(alpha = 0.22f), Offset(w * 0.50f, h * 0.88f), Offset(w * 0.50f, h), 1.dp.toPx())
    }
}

@Composable
fun DeadshotHomeScreen(
    runtime: DeadshotRuntime,
    onTalk: () -> Unit,
    onSettings: () -> Unit,
    onProviderSettings: () -> Unit,
    onModelSettings: () -> Unit
) {
    val context = LocalContext.current
    val audio by AudioUiStateStore.state.collectAsStateWithLifecycle()
    val bootstrap by runtime.offlineBootstrapStatus.collectAsStateWithLifecycle()
    var health by remember(runtime) { mutableStateOf(runtime.brain.health()) }
    var online by remember { mutableStateOf(hasValidatedInternet(context)) }

    LaunchedEffect(runtime) {
        while (true) {
            health = runtime.brain.health()
            delay(1_000L)
        }
    }

    DisposableEffect(context) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                online = manager.getNetworkCapabilities(network)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            }
            override fun onLost(network: Network) {
                online = hasValidatedInternet(context)
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { manager.unregisterNetworkCallback(callback) } }
    }

    val orbState = when (audio.mode) {
        AudioUiMode.LISTENING -> "LISTENING"
        AudioUiMode.THINKING -> "THINKING"
        AudioUiMode.SPEAKING -> "SPEAKING"
        AudioUiMode.ERROR -> "ERROR"
        AudioUiMode.IDLE -> "IDLE"
    }
    val activeMode = if (online) "INTERNET OK" else "NO INTERNET"
    val brainModelStatus = when {
        health.localModelReady -> "QWEN MASTER BRAIN READY"
        bootstrap.startsWith("BLOCKED") && health.optionalOnlineModelReady ->
            "QWEN SETUP BLOCKED · GEMINI KEY SAVED (TEST REQUIRED)"
        bootstrap.startsWith("BLOCKED") -> "OFFLINE CORE · SETUP BLOCKED"
        bootstrap == "CANCELLED" && health.optionalOnlineModelReady ->
            "QWEN SETUP PAUSED · GEMINI KEY SAVED (TEST REQUIRED)"
        bootstrap == "CANCELLED" -> "OFFLINE CORE · SETUP PAUSED"
        health.optionalOnlineModelReady -> "GEMINI KEY SAVED · CLOUD TEST REQUIRED"
        else -> "OFFLINE CORE · PREPARING AUTOMATICALLY"
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(HomeInk)) {
        DeadshotHomeBackdrop(Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0x35010A1C), Color(0x6A020817), Color(0x9901091B)))
        ))
        val orbSize = (maxHeight * 0.36f).coerceIn(164.dp, 232.dp)
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 15.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    modifier = Modifier.size(43.dp).deadshotPressFeedback(onSettings),
                    color = HomePanel,
                    shape = RoundedCornerShape(15.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, HomeCyan.copy(alpha = 0.78f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("⚙", color = HomeCyan, fontSize = 23.sp)
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        modifier = Modifier.deadshotPressFeedback(onProviderSettings),
                        color = HomePanel,
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (activeMode == "INTERNET OK") HomeCyan else HomeViolet)
                    ) {
                        Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(Modifier.size(7.dp).background(if (activeMode == "INTERNET OK") Color(0xFF18E89A) else Color(0xFF8792A8), CircleShape))
                            Text(activeMode, color = if (activeMode == "INTERNET OK") Color(0xFF2CF2B0) else HomeMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("⌄", color = HomeCyan, fontSize = 13.sp)
                        }
                    }
                    Surface(
                        modifier = Modifier.deadshotPressFeedback(onModelSettings),
                        color = HomePanel,
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, HomeBlue.copy(alpha = 0.72f))
                    ) {
                        Text(brainModelStatus, Modifier.padding(horizontal = 11.dp, vertical = 5.dp), color = HomeText, fontSize = 9.sp)
                        if (bootstrap.startsWith("BLOCKED")) {
                            Text(
                                bootstrap.removePrefix("BLOCKED: ").take(110),
                                color = Color(0xFFFF8292),
                                fontSize = 8.sp,
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(top = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("DEADSHOT", color = HomeText, fontSize = 29.sp, fontWeight = FontWeight.Black, letterSpacing = 2.2.sp)
                    Text("AI", color = HomeViolet, fontSize = 29.sp, fontWeight = FontWeight.Black, letterSpacing = 1.0.sp)
                }
                Text("YOUR ULTIMATE AI ASSISTANT", color = HomeText, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.1.sp)
            }

            Box(
                Modifier.fillMaxWidth().height(orbSize + 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(
                        Brush.radialGradient(listOf(HomeCyan.copy(alpha = 0.23f), HomeViolet.copy(alpha = 0.10f), Color.Transparent), c, size.minDimension * 0.54f),
                        size.minDimension * 0.54f, c
                    )
                }
                DeadshotOrb(state = orbState, onClick = onTalk, modifier = Modifier.size(orbSize))
            }
            Text(
                audio.status.ifBlank { "Ready when you are." },
                color = if (audio.mode == AudioUiMode.ERROR) Color(0xFFFF8292) else HomeMuted,
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )

            Surface(
                modifier = Modifier.fillMaxWidth().height(62.dp).deadshotPressFeedback(onTalk),
                color = Color(0xDA030D22),
                shape = RoundedCornerShape(22.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, HomeCyan.copy(alpha = 0.88f))
            ) {
                Row(Modifier.fillMaxSize().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text("🎙", color = HomeCyan, fontSize = 27.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Tap to Talk", color = HomeText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("Speak • Ask • Create", color = HomeCyan, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("〰", color = HomeViolet, fontSize = 25.sp)
                }
            }
            Spacer(Modifier.height(3.dp))
        }
    }
}

private fun hasValidatedInternet(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return@runCatching false
    manager.getNetworkCapabilities(network)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}.getOrDefault(false)
