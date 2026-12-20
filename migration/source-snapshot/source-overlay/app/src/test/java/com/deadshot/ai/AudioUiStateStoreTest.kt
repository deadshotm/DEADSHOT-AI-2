package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioUiEvent
import com.deadshot.ai.core.audio.AudioUiMode
import com.deadshot.ai.core.audio.AudioUiStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioUiStateStoreTest {
    @Test
    fun microphoneErrorsAreRetainedForChatAndOrb() {
        AudioUiStateStore.consumePendingEvents()

        AudioUiStateStore.error("Microphone permission was revoked.")

        assertEquals(AudioUiMode.ERROR, AudioUiStateStore.state.value.mode)
        val event = AudioUiStateStore.consumePendingEvents()
            .filterIsInstance<AudioUiEvent.Error>()
            .single()
        assertEquals("Microphone permission was revoked.", event.message)
        assertEquals("system", event.source)
        assertTrue(event.sequenceId > 0L)
    }

    @Test
    fun typedChatThinkingDrivesOrbAndDoesNotClearNewerErrors() {
        AudioUiStateStore.idle()
        AudioUiStateStore.thinking("Processing a typed request.")
        assertEquals(AudioUiMode.THINKING, AudioUiStateStore.state.value.mode)

        AudioUiStateStore.thinkingFinished()
        assertEquals(AudioUiMode.IDLE, AudioUiStateStore.state.value.mode)

        AudioUiStateStore.thinking("Working with Always-Ready listening.")
        AudioUiStateStore.thinkingFinished(listeningAgain = true)
        assertEquals(AudioUiMode.LISTENING, AudioUiStateStore.state.value.mode)

        AudioUiStateStore.thinking()
        AudioUiStateStore.error("A later microphone error.")
        AudioUiStateStore.thinkingFinished()
        assertEquals(AudioUiMode.ERROR, AudioUiStateStore.state.value.mode)
    }

    @Test
    fun pendingEventsAreConsumedOnceAcrossChatScreenReentry() {
        // Clear events left by another test before starting this scenario.
        AudioUiStateStore.consumePendingEvents()

        val firstId = AudioUiStateStore.transcript("First voice command")
        val environmentId = AudioUiStateStore.environmentalEvent("A doorbell may have sounded")

        // Simulate Chat receiving events, then leaving and being recreated.
        val firstVisit = AudioUiStateStore.consumePendingEvents()
        assertEquals(listOf(firstId, environmentId), firstVisit.map { it.interactionId })
        assertTrue(AudioUiStateStore.consumePendingEvents().isEmpty())

        // Audio continues while the user is on Security; the event is retained
        // and delivered exactly once when Chat is entered again.
        val offScreenId = AudioUiStateStore.transcript("A command received off-screen")
        val secondVisit = AudioUiStateStore.consumePendingEvents()
        assertEquals(listOf(offScreenId), secondVisit.map { it.interactionId })
        assertTrue(AudioUiStateStore.consumePendingEvents().isEmpty())
    }

    @Test
    fun concurrentVoiceAndEnvironmentEventsKeepBothResponses() {
        val startIndex = AudioUiStateStore.events.value.size

        val voiceId = AudioUiStateStore.transcript("Open settings.")
        val environmentId = AudioUiStateStore.environmentalEvent("Doorbell (confidence 0.91)")

        // Complete the older request after the newer interaction has become current.
        AudioUiStateStore.response(voiceId, "Opening settings is not available in this build.")
        AudioUiStateStore.response(environmentId, "A doorbell may have sounded.")

        val emitted = AudioUiStateStore.events.value.drop(startIndex)
        val transcripts = emitted.filterIsInstance<AudioUiEvent.Transcript>()
        val responses = emitted.filterIsInstance<AudioUiEvent.Response>()

        assertEquals(2, transcripts.size)
        assertEquals(2, responses.size)
        assertEquals(voiceId, transcripts[0].interactionId)
        assertEquals("voice", transcripts[0].source)
        assertEquals(environmentId, transcripts[1].interactionId)
        assertEquals("environment", transcripts[1].source)
        assertEquals(voiceId, responses[0].interactionId)
        assertEquals("voice", responses[0].source)
        assertEquals(environmentId, responses[1].interactionId)
        assertEquals("environment", responses[1].source)

        // The older response must not reset or replace the newer interaction's UI state.
        assertEquals(environmentId, AudioUiStateStore.state.value.interactionId)
        assertEquals(AudioUiMode.IDLE, AudioUiStateStore.state.value.mode)
        assertEquals("A doorbell may have sounded.", AudioUiStateStore.state.value.response)
        assertTrue(emitted.zipWithNext().all { (first, second) -> first.sequenceId < second.sequenceId })
    }
}
