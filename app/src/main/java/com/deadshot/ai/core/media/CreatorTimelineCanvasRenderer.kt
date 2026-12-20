package com.deadshot.ai.core.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Supplies a decoded image or the exact decoded video frame for the requested timeline frame.
 *
 * Implementations must resolve IDs through the owner's private asset store and verify provenance
 * and hashes there. Model-provided paths must never be opened directly. For MOVING_FOOTAGE, this
 * provider must return the decoded source-video frame at timelineFrame, not a repeated still.
 */
fun interface CreatorTimelineAssetFrameProvider {
    fun frameFor(asset: CreatorTimelineAsset, timelineFrame: Long): Bitmap?
}

/**
 * A single deterministic Android Canvas frame. The caller owns bitmap lifecycle and must close
 * the result when it is no longer displayed or encoded.
 */
class CreatorRenderedFrame(
    val bitmap: Bitmap,
    val frameIndex: Long,
    val activeClipIds: List<String>,
    val validationWarnings: List<String>,
    val renderWarnings: List<String>,
    val rendererVersion: String = CreatorTimelineCanvasRenderer.VERSION
) : AutoCloseable {
    override fun close() {
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}

/**
 * First local Motion Studio renderer slice: one project frame at a time, bounded to a 2K bitmap.
 *
 * This renders actual Canvas pixels for kinetic typography and deterministic motion-graphic
 * treatments. Video footage and still-image layers require an owner-backed asset frame provider.
 * Chart and map clips deliberately show an explicit data-required placeholder until structured
 * verified chart/map payloads are attached. This class does not encode MP4 or mix audio.
 */
class CreatorTimelineCanvasRenderer(
    private val assetFrameProvider: CreatorTimelineAssetFrameProvider? = null
) {
    fun renderFrame(
        project: CreatorTimelineProject,
        frameIndex: Long,
        trust: CreatorTimelineTrustContext
    ): CreatorRenderedFrame {
        require(frameIndex >= 0L && frameIndex < project.durationFrames) {
            "Preview frame is outside the project duration."
        }

        val report = CreatorTimelineValidator.validate(project, trust)
        require(report.blockers.isEmpty()) {
            "Timeline is blocked from preview: " +
                report.blockers.joinToString { "${it.code} (${it.subjectId})" }
        }

        val active = CreatorFrameMath.activeVisuals(project, frameIndex)
        require(active.isNotEmpty()) { "No visual clip is active at this frame." }

        val canvasSpec = project.canvas
        val pixelCount = canvasSpec.width.toLong() * canvasSpec.height.toLong()
        require(pixelCount > 0L && pixelCount <= MAX_PREVIEW_PIXELS) {
            "Frame exceeds the bounded 2K preview memory budget."
        }
        require(canvasSpec.width <= MAX_LONG_EDGE && canvasSpec.height <= MAX_LONG_EDGE &&
            min(canvasSpec.width, canvasSpec.height) <= MAX_SHORT_EDGE) {
            "Canvas dimensions exceed the supported 2K frame size."
        }

        val bitmap = Bitmap.createBitmap(
            canvasSpec.width,
            canvasSpec.height,
            Bitmap.Config.ARGB_8888
        )
        val warnings = mutableListOf<String>()
        try {
            val canvas = Canvas(bitmap)
            drawBackground(canvas, project)
            active.forEach { state ->
                drawVisualClip(canvas, project, state, frameIndex, warnings)
            }
            return CreatorRenderedFrame(
                bitmap = bitmap,
                frameIndex = frameIndex,
                activeClipIds = active.map { it.clip.id },
                validationWarnings = report.warnings.map { "${it.code}: ${it.message}" },
                renderWarnings = warnings.toList()
            )
        } catch (error: Exception) {
            if (!bitmap.isRecycled) bitmap.recycle()
            throw error
        }
    }

    private fun drawVisualClip(
        canvas: Canvas,
        project: CreatorTimelineProject,
        state: CreatorVisualFrameState,
        frameIndex: Long,
        warnings: MutableList<String>
    ) {
        val clip = state.clip
        val progress = state.easedProgress
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()

        when (clip.visualTreatment) {
            CreatorVisualTreatment.STATIC_IMAGE -> {
                drawAssetFrame(canvas, project, clip, frameIndex, progress, moving = false)
            }
            CreatorVisualTreatment.MOVING_FOOTAGE -> {
                drawAssetFrame(canvas, project, clip, frameIndex, progress, moving = true)
            }
            CreatorVisualTreatment.ANIMATED_GRAPHIC -> {
                drawAnimatedGraphic(canvas, progress)
                drawClipCopy(canvas, project, clip, progress)
            }
            CreatorVisualTreatment.ANIMATED_CHART -> {
                drawDataRequiredPanel(canvas, "CHART DATA REQUIRED")
                drawClipCopy(canvas, project, clip, progress)
                warnings += "Clip ${clip.id}: chart is a labelled placeholder; verified chart points are not yet part of the timeline contract."
            }
            CreatorVisualTreatment.ANIMATED_MAP -> {
                drawDataRequiredPanel(canvas, "MAP COORDINATES REQUIRED")
                drawClipCopy(canvas, project, clip, progress)
                warnings += "Clip ${clip.id}: map is a labelled placeholder; geographic coordinates are not yet part of the timeline contract."
            }
            CreatorVisualTreatment.SCIENTIFIC_SIMULATION -> {
                drawScientificOrbit(canvas, progress)
                drawIllustrativeLabel(canvas)
                drawClipCopy(canvas, project, clip, progress)
            }
            CreatorVisualTreatment.KINETIC_TYPOGRAPHY -> {
                drawKineticTypography(canvas, project, clip, progress)
            }
            CreatorVisualTreatment.SPLIT_SCREEN_COMPARISON -> {
                drawSplitScreen(canvas, project, clip, progress)
            }
            null -> error("Validated visual clip has no visual treatment.")
        }
    }

    private fun drawBackground(canvas: Canvas, project: CreatorTimelineProject) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width, height,
                intArrayOf(Color.rgb(4, 9, 20), Color.rgb(9, 25, 45), Color.rgb(8, 12, 28)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width, height, paint)

        // Stable project-seeded particles: the same project and frame always produce the same field.
        val random = Random(project.id.hashCode())
        val stars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 85 }
        repeat(72) {
            val x = random.nextFloat() * width
            val y = random.nextFloat() * height
            val radius = 0.7f + random.nextFloat() * 1.8f
            canvas.drawCircle(x, y, radius, stars)
        }
    }

    private fun drawAssetFrame(
        canvas: Canvas,
        project: CreatorTimelineProject,
        clip: CreatorTimelineClip,
        frameIndex: Long,
        progress: Float,
        moving: Boolean
    ) {
        require(clip.assetIds.size == 1) {
            "Clip ${clip.id}: this renderer slice requires exactly one resolved media asset per footage/image clip."
        }
        val asset = project.assets.firstOrNull { it.id == clip.assetIds.single() }
            ?: error("Clip ${clip.id}: declared media asset is missing from the project.")
        val provider = assetFrameProvider
            ?: error("Clip ${clip.id}: media provider is not connected; the renderer will not invent footage.")
        val source = provider.frameFor(asset, frameIndex)
            ?: error("Clip ${clip.id}: no decoded media frame was available from the trusted asset store.")
        require(!source.isRecycled && source.width > 0 && source.height > 0) {
            "Clip ${clip.id}: the asset provider returned an invalid bitmap."
        }

        val destination = RectF(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat())
        val sourceRect = if (moving) movingCrop(source, progress) else centerCrop(source, destination)
        canvas.drawBitmap(
            source,
            sourceRect,
            destination,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )
        drawBottomShade(canvas)
    }

    private fun centerCrop(source: Bitmap, destination: RectF): Rect {
        val targetAspect = destination.width() / destination.height()
        val sourceAspect = source.width.toFloat() / source.height.toFloat()
        return if (sourceAspect > targetAspect) {
            val cropWidth = (source.height * targetAspect).toInt().coerceIn(1, source.width)
            val left = (source.width - cropWidth) / 2
            Rect(left, 0, left + cropWidth, source.height)
        } else {
            val cropHeight = (source.width / targetAspect).toInt().coerceIn(1, source.height)
            val top = (source.height - cropHeight) / 2
            Rect(0, top, source.width, top + cropHeight)
        }
    }

    private fun movingCrop(source: Bitmap, progress: Float): Rect {
        // A restrained pan window is applied on top of the source video's decoded frame.
        val cropWidth = (source.width * 0.92f).toInt().coerceIn(1, source.width)
        val cropHeight = (source.height * 0.92f).toInt().coerceIn(1, source.height)
        val maxLeft = source.width - cropWidth
        val maxTop = source.height - cropHeight
        val left = (maxLeft * progress.coerceIn(0f, 1f)).toInt().coerceIn(0, maxLeft)
        val top = (maxTop * (1f - progress.coerceIn(0f, 1f))).toInt().coerceIn(0, maxTop)
        return Rect(left, top, left + cropWidth, top + cropHeight)
    }

    private fun drawBottomShade(canvas: Canvas) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, height * 0.48f, 0f, height,
                intArrayOf(Color.TRANSPARENT, Color.argb(205, 2, 7, 18)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, height * 0.48f, width, height, paint)
    }

    private fun drawAnimatedGraphic(canvas: Canvas, progress: Float) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val cx = width * 0.68f
        val cy = height * 0.48f
        val radius = min(width, height) * 0.22f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ACCENT
            style = Paint.Style.STROKE
            strokeWidth = max(2f, min(width, height) * 0.003f)
            alpha = 170
        }
        canvas.drawCircle(cx, cy, radius, ring)
        ring.alpha = 85
        canvas.drawCircle(cx, cy, radius * 1.32f, ring)
        val arc = RectF(cx - radius * 1.22f, cy - radius * 1.22f, cx + radius * 1.22f, cy + radius * 1.22f)
        ring.alpha = 230
        canvas.drawArc(arc, -90f, 300f * progress, false, ring)

        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(105, 190, 255)
            setShadowLayer(radius * 0.22f, 0f, 0f, ACCENT)
        }
        canvas.drawCircle(cx, cy, radius * (0.08f + 0.07f * progress), core)
        core.clearShadowLayer()
    }

    private fun drawScientificOrbit(canvas: Canvas, progress: Float) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val cx = width * 0.69f
        val cy = height * 0.48f
        val orbitRadius = min(width, height) * 0.28f
        val orbit = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(155, 115, 190, 255)
            style = Paint.Style.STROKE
            strokeWidth = max(2f, min(width, height) * 0.002f)
        }
        canvas.drawOval(
            RectF(cx - orbitRadius, cy - orbitRadius * 0.54f, cx + orbitRadius, cy + orbitRadius * 0.54f),
            orbit
        )
        canvas.drawOval(
            RectF(cx - orbitRadius * 0.78f, cy - orbitRadius * 0.78f, cx + orbitRadius * 0.78f, cy + orbitRadius * 0.78f),
            orbit
        )
        val angle = progress * 6.2831853f
        val px = cx + kotlin.math.cos(angle) * orbitRadius
        val py = cy + kotlin.math.sin(angle) * orbitRadius * 0.54f
        val planet = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(77, 161, 239) }
        canvas.drawCircle(cx, cy, orbitRadius * 0.17f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(234, 171, 99)
        })
        canvas.drawCircle(px, py, orbitRadius * 0.055f, planet)
    }

    private fun drawIllustrativeLabel(canvas: Canvas) {
        val paint = textPaint(min(canvas.width, canvas.height) * 0.018f, Color.rgb(202, 216, 232), bold = true)
        paint.alpha = 180
        canvas.drawText("ILLUSTRATIVE MODEL", canvas.width * 0.06f, canvas.height * 0.90f, paint)
    }

    private fun drawDataRequiredPanel(canvas: Canvas, message: String) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(35, 145, 190, 235)
            strokeWidth = 1f
        }
        for (i in 1..5) {
            val y = height * i / 6f
            canvas.drawLine(width * 0.12f, y, width * 0.88f, y, grid)
        }
        for (i in 1..7) {
            val x = width * i / 8f
            canvas.drawLine(x, height * 0.18f, x, height * 0.78f, grid)
        }
        val paint = textPaint(min(width, height) * 0.035f, Color.rgb(255, 209, 130), bold = true)
        canvas.drawText(message, width * 0.08f, height * 0.48f, paint)
    }

    private fun drawKineticTypography(
        canvas: Canvas,
        project: CreatorTimelineProject,
        clip: CreatorTimelineClip,
        progress: Float
    ) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(155, 3, 9, 22)
        }
        canvas.drawRoundRect(
            RectF(width * 0.055f, height * 0.18f, width * 0.945f, height * 0.82f),
            height * 0.035f,
            height * 0.035f,
            panel
        )
        val headline = clip.headlineText?.takeIf { it.isNotBlank() } ?: project.title
        val titlePaint = textPaint(min(width, height) * 0.075f, Color.WHITE, bold = true)
        titlePaint.alpha = (255f * progress).toInt().coerceIn(0, 255)
        drawWrappedText(
            canvas, headline, titlePaint,
            width * 0.105f, height * 0.39f, width * 0.79f,
            min(width, height) * 0.095f, 3
        )

        val support = clip.supportingText
        if (!support.isNullOrBlank()) {
            val bodyPaint = textPaint(min(width, height) * 0.031f, Color.rgb(194, 211, 231), bold = false)
            bodyPaint.alpha = (230f * CreatorFrameMath.easeOutCubic(progress)).toInt().coerceIn(0, 230)
            drawWrappedText(
                canvas, support, bodyPaint,
                width * 0.11f, height * 0.68f, width * 0.77f,
                min(width, height) * 0.047f, 4
            )
        }
    }

    private fun drawClipCopy(
        canvas: Canvas,
        project: CreatorTimelineProject,
        clip: CreatorTimelineClip,
        progress: Float
    ) {
        val text = clip.headlineText?.takeIf { it.isNotBlank() } ?: project.title
        val paint = textPaint(min(canvas.width, canvas.height) * 0.046f, Color.WHITE, bold = true)
        paint.alpha = (235f * progress).toInt().coerceIn(0, 235)
        drawWrappedText(
            canvas, text, paint,
            canvas.width * 0.07f, canvas.height * 0.78f,
            canvas.width * 0.84f, min(canvas.width, canvas.height) * 0.06f, 2
        )
        if (!clip.supportingText.isNullOrBlank()) {
            val supporting = textPaint(min(canvas.width, canvas.height) * 0.024f, Color.rgb(190, 208, 228))
            supporting.alpha = 225
            drawWrappedText(
                canvas, clip.supportingText, supporting,
                canvas.width * 0.07f, canvas.height * 0.88f,
                canvas.width * 0.84f, min(canvas.width, canvas.height) * 0.035f, 2
            )
        }
    }

    private fun drawSplitScreen(
        canvas: Canvas,
        project: CreatorTimelineProject,
        clip: CreatorTimelineClip,
        progress: Float
    ) {
        val width = canvas.width.toFloat()
        val height = canvas.height.toFloat()
        val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 100, 175, 245) }
        val left = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(85, 62, 124, 196) }
        val right = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(85, 197, 133, 69) }
        canvas.drawRect(0f, 0f, width * 0.5f, height, left)
        canvas.drawRect(width * 0.5f, 0f, width, height, right)
        canvas.drawRect(width * 0.5f - 1f, 0f, width * 0.5f + 1f, height, divider)
        val labelPaint = textPaint(min(width, height) * 0.045f, Color.WHITE, bold = true)
        canvas.drawText("A", width * 0.22f, height * 0.43f, labelPaint)
        canvas.drawText("B", width * 0.72f, height * 0.43f, labelPaint)
        val headline = clip.headlineText?.takeIf { it.isNotBlank() } ?: project.title
        val titlePaint = textPaint(min(width, height) * 0.04f, Color.WHITE, bold = true)
        titlePaint.alpha = (245f * progress).toInt().coerceIn(0, 245)
        drawWrappedText(
            canvas, headline, titlePaint,
            width * 0.06f, height * 0.68f, width * 0.88f,
            min(width, height) * 0.052f, 2
        )
        if (!clip.supportingText.isNullOrBlank()) {
            val supportPaint = textPaint(min(width, height) * 0.024f, Color.rgb(225, 233, 244))
            drawWrappedText(
                canvas, clip.supportingText, supportPaint,
                width * 0.06f, height * 0.82f, width * 0.88f,
                min(width, height) * 0.034f, 2
            )
        }
    }


    private fun textPaint(size: Float, color: Int, bold: Boolean = false): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size.coerceAtLeast(12f)
            typeface = Typeface.create(
                "sans-serif",
                if (bold) Typeface.BOLD else Typeface.NORMAL
            )
        }

    private fun drawWrappedText(
        canvas: Canvas,
        rawText: String,
        paint: Paint,
        x: Float,
        firstBaseline: Float,
        maxWidth: Float,
        lineHeight: Float,
        maxLines: Int
    ) {
        val words = rawText.replace('\n', ' ').trim().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (current.isNotEmpty() && paint.measureText(candidate) > maxWidth) {
                lines += current
                current = word
                if (lines.size >= maxLines) break
            } else {
                current = candidate
            }
        }
        if (lines.size < maxLines && current.isNotEmpty()) lines += current
        lines.take(maxLines).forEachIndexed { index, line ->
            canvas.drawText(line, x, firstBaseline + lineHeight * index, paint)
        }
    }

    companion object {
        const val VERSION = "0.1.0-canvas"
        private const val MAX_LONG_EDGE = 2_560
        private const val MAX_SHORT_EDGE = 1_440
        private const val MAX_PREVIEW_PIXELS = 3_686_400L
        private val ACCENT: Int = Color.rgb(73, 171, 255)
    }
}
