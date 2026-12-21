package com.deadshot.ai.core.audio

import java.util.ArrayDeque

/** A queued PCM frame plus whether a dropped audio window requires recognizer reset. */
internal data class QueuedWakeWordFrame(
    val samples: FloatArray,
    val resetRecognizerBefore: Boolean,
)

/**
 * Small bounded frame buffer used by the real-time wake-word worker.
 *
 * The owner serializes access with its frame lock. On overflow, stale queued
 * frames are discarded as one discontinuous window and the next frame is
 * marked for a recognizer reset. This avoids unbounded latency/memory growth
 * and avoids silently joining audio from opposite sides of a dropped window.
 */
internal class WakeWordFrameBuffer(private val maxQueuedFrames: Int) {
    private val frames = ArrayDeque<FloatArray>()
    private var resetBeforeNextFrame = false

    var droppedFrameCount: Long = 0L
        private set

    init {
        require(maxQueuedFrames > 0) { "Wake-word queue capacity must be positive." }
    }

    val size: Int
        get() = frames.size

    fun offer(samples: FloatArray): Boolean {
        if (samples.isEmpty()) return false
        if (frames.size >= maxQueuedFrames) {
            droppedFrameCount += frames.size.toLong()
            frames.clear()
            resetBeforeNextFrame = true
        }
        frames.addLast(samples.copyOf())
        return true
    }

    fun poll(): QueuedWakeWordFrame? {
        val samples = frames.pollFirst() ?: return null
        val reset = resetBeforeNextFrame
        resetBeforeNextFrame = false
        return QueuedWakeWordFrame(samples, reset)
    }

    /** Called after a wake hit or shutdown, when the caller resets/abandons KWS state. */
    fun discardPending() {
        droppedFrameCount += frames.size.toLong()
        frames.clear()
        resetBeforeNextFrame = false
    }
}
