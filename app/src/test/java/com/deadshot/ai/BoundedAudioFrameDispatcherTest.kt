package com.deadshot.ai

import com.deadshot.ai.core.audio.BoundedAudioFrameDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

class BoundedAudioFrameDispatcherTest {
    @Test
    fun queueIsBoundedAndSignalsAFrameGapAfterDroppingOldestPendingFrame() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val lastProcessed = CountDownLatch(1)
        val processed = CopyOnWriteArrayList<Pair<Int, Boolean>>()

        val dispatcher = BoundedAudioFrameDispatcher(
            maxQueuedFrames = 2,
            processFrame = { samples, discontinuity ->
                val value = samples.single().toInt()
                if (value == 1) {
                    firstStarted.countDown()
                    check(releaseFirst.await(2, TimeUnit.SECONDS)) {
                        "Test did not release the in-flight frame."
                    }
                }
                processed += value to discontinuity
                if (value == 4) lastProcessed.countDown()
            }
        )

        try {
            val first = floatArrayOf(1f)
            dispatcher.submit(first)
            first[0] = 99f // The worker must own a copy, not this caller's mutable buffer.
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

            dispatcher.submit(floatArrayOf(2f))
            dispatcher.submit(floatArrayOf(3f))
            dispatcher.submit(floatArrayOf(4f)) // Capacity 2: frame 2 is dropped.
            assertEquals(1L, dispatcher.droppedFrameCount())

            releaseFirst.countDown()
            assertTrue(lastProcessed.await(2, TimeUnit.SECONDS))
        } finally {
            releaseFirst.countDown()
            dispatcher.close()
        }

        assertEquals(
            listOf(1 to false, 3 to true, 4 to false),
            processed.toList()
        )
    }

    @Test
    fun closeDropsQueuedWorkAndRunsReleaseAfterInFlightFrame() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val released = CountDownLatch(1)
        val processed = CopyOnWriteArrayList<Int>()

        val dispatcher = BoundedAudioFrameDispatcher(
            maxQueuedFrames = 3,
            processFrame = { samples, _ ->
                processed += samples.single().toInt()
                if (samples.single().toInt() == 1) {
                    started.countDown()
                    check(release.await(2, TimeUnit.SECONDS))
                }
            },
            onClose = { released.countDown() }
        )

        dispatcher.submit(floatArrayOf(1f))
        assertTrue(started.await(2, TimeUnit.SECONDS))
        dispatcher.submit(floatArrayOf(2f))
        dispatcher.close()
        release.countDown()

        assertTrue(released.await(2, TimeUnit.SECONDS))
        assertEquals(listOf(1), processed.toList())
    }
}
