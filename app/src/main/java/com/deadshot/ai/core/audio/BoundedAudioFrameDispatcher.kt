package com.deadshot.ai.core.audio

import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serial, bounded hand-off for native audio processors.
 *
 * AudioRecord must not wait for neural inference. The queue preserves frame order
 * while healthy; if inference falls behind, it drops the oldest queued frame and
 * marks the next delivered frame as discontinuous so the consumer can reset state
 * instead of decoding across a gap. Memory use is bounded by [maxQueuedFrames].
 */
internal class BoundedAudioFrameDispatcher(
    private val maxQueuedFrames: Int,
    private val processFrame: (samples: FloatArray, discontinuity: Boolean) -> Unit,
    private val onProcessingError: (Throwable) -> Unit = {},
    private val onClose: () -> Unit = {}
) : Closeable {
    private data class QueuedFrame(
        val samples: FloatArray,
        val discontinuity: Boolean
    )

    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private val queue = ArrayDeque<FloatArray>()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Deadshot-AudioProcessor").apply {
            priority = Thread.NORM_PRIORITY
        }
    }

    private var workerScheduled = false
    private var discontinuityPending = false
    private var droppedFrames = 0L

    init {
        require(maxQueuedFrames > 0) { "Audio frame queue capacity must be positive." }
    }

    fun submit(samples: FloatArray) {
        if (closed.get() || samples.isEmpty()) return

        val scheduleWorker = synchronized(lock) {
            if (closed.get()) return
            if (queue.size >= maxQueuedFrames) {
                queue.removeFirst()
                discontinuityPending = true
                droppedFrames += 1L
            }
            queue.addLast(samples.copyOf())
            if (workerScheduled) {
                false
            } else {
                workerScheduled = true
                true
            }
        }

        if (scheduleWorker) {
            try {
                executor.execute(::drainQueue)
            } catch (rejected: RejectedExecutionException) {
                synchronized(lock) {
                    workerScheduled = false
                    queue.clear()
                    discontinuityPending = false
                }
                if (!closed.get()) runCatching { onProcessingError(rejected) }
            }
        }
    }

    private fun drainQueue() {
        while (true) {
            val next = synchronized(lock) {
                when {
                    closed.get() -> {
                        queue.clear()
                        workerScheduled = false
                        null
                    }
                    queue.isEmpty() -> {
                        workerScheduled = false
                        null
                    }
                    else -> {
                        val frame = queue.removeFirst()
                        val hadGap = discontinuityPending
                        discontinuityPending = false
                        QueuedFrame(frame, hadGap)
                    }
                }
            } ?: return

            try {
                processFrame(next.samples, next.discontinuity)
            } catch (error: Throwable) {
                if (!closed.get()) runCatching { onProcessingError(error) }
            }
        }
    }

    /** Drop stale queued frames after a consumer has explicitly reset its native state. */
    fun clearPendingFrames() {
        synchronized(lock) {
            queue.clear()
            discontinuityPending = false
        }
    }

    internal fun droppedFrameCount(): Long = synchronized(lock) { droppedFrames }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(lock) {
            queue.clear()
            discontinuityPending = false
        }

        // Enqueue native release after any in-flight processor invocation.
        try {
            executor.execute {
                runCatching { onClose() }
            }
            executor.shutdown()
        } catch (_: RejectedExecutionException) {
            executor.shutdownNow()
            runCatching { onClose() }
        }
    }
}
