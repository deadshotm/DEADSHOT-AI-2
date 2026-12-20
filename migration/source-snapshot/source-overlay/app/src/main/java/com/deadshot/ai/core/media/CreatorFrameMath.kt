package com.deadshot.ai.core.media

/**
 * Pure frame-time calculations shared by preview and final renderers.
 * All clip ranges use half-open intervals: [startFrame, startFrame + durationFrames).
 */
data class CreatorVisualFrameState(
    val clip: CreatorTimelineClip,
    val progress: Float,
    val easedProgress: Float
)

object CreatorFrameMath {
    fun progressAt(frame: Long, startFrame: Long, durationFrames: Long): Float {
        if (startFrame < 0L || durationFrames <= 0L || frame <= startFrame) return 0f
        val elapsed = frame - startFrame
        if (elapsed >= durationFrames) return 1f
        return (elapsed.toDouble() / durationFrames.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun easeOutCubic(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val inverse = 1f - t
        return 1f - inverse * inverse * inverse
    }

    fun easeInOutCubic(progress: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        return if (t < 0.5f) {
            4f * t * t * t
        } else {
            val inverse = -2f * t + 2f
            1f - inverse * inverse * inverse / 2f
        }
    }

    fun activeVisuals(project: CreatorTimelineProject, frame: Long): List<CreatorVisualFrameState> {
        return project.clips.asSequence()
            .filter { clip ->
                clip.track.isVisual &&
                    clip.startFrame >= 0L &&
                    clip.durationFrames > 0L &&
                    frame >= clip.startFrame &&
                    frame - clip.startFrame < clip.durationFrames
            }
            .map { clip ->
                val progress = progressAt(frame, clip.startFrame, clip.durationFrames)
                CreatorVisualFrameState(
                    clip = clip,
                    progress = progress,
                    easedProgress = easeInOutCubic(progress)
                )
            }
            // Track order is the declared compositing order; start frame stabilizes
            // the ordering of concurrent clips on the same track.
            .sortedWith(compareBy<CreatorVisualFrameState> { it.clip.track.ordinal }
                .thenBy { it.clip.startFrame }
                .thenBy { it.clip.id })
            .toList()
    }

    fun frameToMillis(
        frame: Long,
        frameRateNumerator: Int,
        frameRateDenominator: Int
    ): Long {
        require(frame >= 0L) { "Frame index cannot be negative." }
        require(frameRateNumerator > 0 && frameRateDenominator > 0) {
            "Frame rate must be a positive rational value."
        }
        return (frame.toDouble() * frameRateDenominator.toDouble() * 1_000.0 /
            frameRateNumerator.toDouble()).toLong()
    }
}
