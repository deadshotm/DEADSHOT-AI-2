package com.deadshot.ai

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal data class OrbMotionProfile(
    val rotationMillis: Int,
    val pulseMillis: Int,
    val minimumScale: Float,
    val maximumScale: Float,
    val glowAlpha: Float,
    val error: Boolean = false
)

internal fun orbMotionProfile(state: String): OrbMotionProfile {
    val value = state.trim().uppercase()
    return when {
        value.contains("ERROR") ->
            OrbMotionProfile(24_000, 1_350, 0.985f, 1.008f, 0.14f, true)
        value.contains("SPEAK") ->
            OrbMotionProfile(6_800, 430, 0.985f, 1.055f, 0.62f)
        value.contains("LISTEN") ->
            OrbMotionProfile(8_200, 900, 0.975f, 1.038f, 0.54f)
        value.contains("THINK") || value.contains("PROCESS") ||
            value.contains("GENERAT") || value.contains("EXECUT") ->
            OrbMotionProfile(3_800, 610, 0.965f, 1.060f, 0.78f)
        else ->
            OrbMotionProfile(22_000, 2_100, 0.985f, 1.018f, 0.30f)
    }
}

/**
 * Native, state-driven rendering of the user's silver/cyan/violet spiral Orb.
 * The layered metallic blades, orbital rails and luminous nucleus are drawn
 * directly by Compose Canvas; no static Orb #10 bitmap is used.
 */
@Composable
fun DeadshotOrb(
    state: String = "IDLE",
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val profile = orbMotionProfile(state)
    val motion = rememberInfiniteTransition(label = "deadshot-spiral-orb")
    val rotation by motion.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(profile.rotationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb-rotation"
    )
    val pulse by motion.animateFloat(
        initialValue = profile.minimumScale,
        targetValue = profile.maximumScale,
        animationSpec = infiniteRepeatable(
            animation = tween(profile.pulseMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb-pulse"
    )

    Canvas(
        modifier = modifier
            .size(if (compact) 58.dp else 232.dp)
            .then(if (onClick != null) Modifier.deadshotPressFeedback(onClick) else Modifier)
            .semantics { contentDescription = "DEADSHOT AI spiral Orb, state $state" }
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val unit = size.minDimension
        val scale = pulse
        val cyan = Color(0xFF39C8FF)
        val blue = Color(0xFF2369F5)
        val violet = Color(0xFFAC5CFF)
        val silver = Color(0xFFEAF4FF)
        val dark = Color(0xFF07142D)
        val glow = if (profile.error) Color(0xFFFF5B70) else cyan

        drawCircle(
            brush = Brush.radialGradient(
                listOf(glow.copy(alpha = profile.glowAlpha), blue.copy(alpha = 0.18f), Color.Transparent),
                center = center,
                radius = unit * 0.50f
            ),
            radius = unit * 0.50f,
            center = center
        )
        drawCircle(
            color = cyan.copy(alpha = 0.23f),
            radius = unit * 0.455f,
            center = center,
            style = Stroke(width = unit * 0.005f)
        )

        // Slow counter-rotating gyroscope rails remain visible in every state.
        rotate(-rotation * 0.42f, pivot = center) {
            drawOval(
                brush = Brush.sweepGradient(listOf(silver, cyan, blue, violet, silver), center),
                topLeft = Offset(center.x - unit * 0.46f, center.y - unit * 0.19f),
                size = Size(unit * 0.92f, unit * 0.38f),
                style = Stroke(width = unit * 0.012f, cap = StrokeCap.Round)
            )
        }
        rotate(rotation * 0.58f, pivot = center) {
            drawOval(
                color = violet.copy(alpha = 0.82f),
                topLeft = Offset(center.x - unit * 0.42f, center.y - unit * 0.28f),
                size = Size(unit * 0.84f, unit * 0.56f),
                style = Stroke(width = unit * 0.008f, cap = StrokeCap.Round)
            )
        }

        rotate(rotation, pivot = center) {
            val bladeBrush = Brush.sweepGradient(
                listOf(silver, cyan, blue, violet, silver, Color(0xFFB7CFFF)),
                center
            )
            for (index in 0..3) {
                rotate(index * 90f, pivot = center) {
                    val blade = Path().apply {
                        moveTo(center.x - unit * 0.04f, center.y - unit * 0.10f)
                        cubicTo(
                            center.x + unit * 0.02f, center.y - unit * 0.23f,
                            center.x + unit * 0.20f, center.y - unit * 0.38f,
                            center.x + unit * 0.39f, center.y - unit * 0.31f
                        )
                        cubicTo(
                            center.x + unit * 0.30f, center.y - unit * 0.16f,
                            center.x + unit * 0.16f, center.y - unit * 0.06f,
                            center.x + unit * 0.05f, center.y + unit * 0.04f
                        )
                    }
                    drawPath(
                        blade,
                        brush = bladeBrush,
                        style = Stroke(width = unit * 0.055f, cap = StrokeCap.Round)
                    )
                    drawPath(
                        blade,
                        color = silver.copy(alpha = 0.50f),
                        style = Stroke(width = unit * 0.012f, cap = StrokeCap.Round)
                    )
                }
            }
        }

        // A second, offset orbit adds depth without an expensive bitmap or 3D runtime.
        rotate(-rotation * 0.72f, pivot = center) {
            drawArc(
                color = cyan.copy(alpha = 0.86f),
                startAngle = 198f,
                sweepAngle = 152f,
                useCenter = false,
                topLeft = Offset(center.x - unit * 0.49f, center.y - unit * 0.28f),
                size = Size(unit * 0.98f, unit * 0.56f),
                style = Stroke(width = unit * 0.010f, cap = StrokeCap.Round)
            )
            drawArc(
                color = violet.copy(alpha = 0.90f),
                startAngle = 18f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(center.x - unit * 0.43f, center.y - unit * 0.43f),
                size = Size(unit * 0.86f, unit * 0.86f),
                style = Stroke(width = unit * 0.009f, cap = StrokeCap.Round)
            )
        }

        // Dark inner well and bright quantum core.
        drawCircle(dark.copy(alpha = 0.86f), radius = unit * 0.205f, center = center)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White, Color(0xFF9CEEFF), cyan, blue, violet.copy(alpha = 0.78f), dark),
                center = Offset(center.x - unit * 0.035f, center.y - unit * 0.045f),
                radius = unit * 0.205f
            ),
            radius = unit * 0.135f * scale,
            center = center
        )
        drawCircle(Color.White.copy(alpha = 0.94f), radius = unit * 0.014f, center = Offset(center.x - unit * 0.035f, center.y - unit * 0.05f))
    }
}
