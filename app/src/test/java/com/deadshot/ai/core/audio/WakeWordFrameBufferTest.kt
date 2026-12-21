package com.deadshot.ai.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordFrameBufferTest {
    @Test
    fun simulatedRealtimeProducerAndDecoderKeepFrameOrderWhenDecoderKeepsUp() {
        val buffer = WakeWordFrameBuffer(maxQueuedFrames = 10)
        val decoded = mutableListOf<Int>()

        // Simulate ten 100 ms microphone frames per second and a decoder that
        // consumes each frame before the next capture interval.
        repeat(30) { frameId ->
            assertTrue(buffer.offer(frame(frameId)))
            val next = buffer.poll()
            assertNotNull(next)
            assertFalse(requireNotNull(next).resetRecognizerBefore)
            decoded += sampleId(next.samples)
        }

        assertEquals((0 until 30).toList(), decoded)
        assertEquals(0L, buffer.droppedFrameCount)
    }

    @Test
    fun simulatedSlowDecoderGetsBoundedQueueAndExplicitStreamResetOnOverflow() {
        val buffer = WakeWordFrameBuffer(maxQueuedFrames = 4)
        val decoded = mutableListOf<QueuedWakeWordFrame>()

        // Simulate a 10 fps microphone with a 5 fps decoder. Once the one-second
        // backlog fills, stale frames are discarded and the next frame requests reset.
        repeat(12) { frameId ->
            assertTrue(buffer.offer(frame(frameId)))
            if (frameId % 2 == 1) {
                buffer.poll()?.let(decoded::add)
            }
            assertTrue("Queue must remain bounded", buffer.size <= 4)
        }
        while (true) decoded.add(buffer.poll() ?: break)

        assertTrue(decoded.any { it.resetRecognizerBefore })
        assertTrue(buffer.droppedFrameCount > 0L)
        assertTrue(buffer.size <= 4)
        val resetIndex = decoded.indexOfFirst { it.resetRecognizerBefore }
        assertTrue(resetIndex >= 0)
        assertEquals(7, sampleId(decoded[resetIndex].samples))
    }

    @Test
    fun bufferOwnsPcmSamplesAndDoesNotRetainCallerMutableArray() {
        val buffer = WakeWordFrameBuffer(maxQueuedFrames = 2)
        val input = frame(42)
        assertTrue(buffer.offer(input))
        input.fill(-1f)

        val queued = requireNotNull(buffer.poll())
        assertEquals(42, sampleId(queued.samples))
    }

    @Test
    fun wakeDetectionCanDiscardQueuedFramesBeforeCommandCapture() {
        val buffer = WakeWordFrameBuffer(maxQueuedFrames = 5)
        repeat(4) { assertTrue(buffer.offer(frame(it))) }

        // The coordinator switches to command mode on a wake hit; queued frames
        // must not continue through the wake recognizer as stale post-wake audio.
        buffer.discardPending()

        assertNull(buffer.poll())
        assertEquals(4L, buffer.droppedFrameCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroCapacityIsRejected() {
        WakeWordFrameBuffer(maxQueuedFrames = 0)
    }

    private fun frame(id: Int) = FloatArray(1_600) { id.toFloat() }
    private fun sampleId(samples: FloatArray) = samples.first().toInt()
}
