package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioFrameBus
import com.deadshot.ai.core.audio.AudioFrameProcessor
import com.deadshot.ai.core.audio.AudioIntelligenceCoordinator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class AudioIntelligenceCoordinatorTest {
    @Test
    fun routesWakeCommandAndOptInEnvironmentWithoutOpeningAnotherMicrophone() {
        val wakeFrames = AtomicInteger()
        val commandFrames = AtomicInteger()
        val environmentFrames = AtomicInteger()
        val wakeCallbacks = AtomicInteger()
        val wake = AudioFrameProcessor { _, _ -> wakeFrames.incrementAndGet() }
        val command = AudioFrameProcessor { _, _ -> commandFrames.incrementAndGet() }
        val environment = AudioFrameProcessor { _, _ -> environmentFrames.incrementAndGet() }
        val coordinator = AudioIntelligenceCoordinator(
            wakeWordProcessor = wake,
            commandVadProcessor = command,
            environmentProcessor = environment,
            onWakeWord = { wakeCallbacks.incrementAndGet() },
        )
        val baseline = AudioFrameBus.processorCount()
        try {
            coordinator.attach()
            assertEquals(baseline + 1, AudioFrameBus.processorCount())

            AudioFrameBus.publish(FloatArray(1_600), 16_000)
            assertEquals(1, wakeFrames.get())
            assertEquals(0, commandFrames.get())
            assertEquals(0, environmentFrames.get())

            coordinator.onWakeWordDetected("deadshot")
            assertEquals(1, wakeCallbacks.get())
            AudioFrameBus.publish(FloatArray(1_600), 16_000)
            assertEquals(1, wakeFrames.get())
            assertEquals(1, commandFrames.get())
            assertEquals(0, environmentFrames.get())

            // A second wake callback during command capture must not restart the UI session.
            coordinator.onWakeWordDetected("deadshot")
            assertEquals(1, wakeCallbacks.get())

            coordinator.setEnvironmentMonitoring(true)
            AudioFrameBus.publish(FloatArray(1_600), 16_000)
            assertEquals(1, wakeFrames.get())
            assertEquals(2, commandFrames.get())
            assertEquals(1, environmentFrames.get())

            coordinator.finishCommand()
            AudioFrameBus.publish(FloatArray(1_600), 16_000)
            assertEquals(2, wakeFrames.get())
            assertEquals(2, commandFrames.get())
            assertEquals(2, environmentFrames.get())
        } finally {
            coordinator.close()
        }

        assertEquals(baseline, AudioFrameBus.processorCount())
        AudioFrameBus.publish(FloatArray(1_600), 16_000)
        assertEquals(2, wakeFrames.get())
    }
}
