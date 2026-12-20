package com.deadshot.ai.core.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class AudioUiMode { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

data class AudioUiState(
    val mode: AudioUiMode = AudioUiMode.IDLE,
    val status: String = "Audio is idle.",
    val interactionId: Long = 0L,
    val transcript: String = "",
    val response: String? = null,
    val source: String = "voice",
)

sealed class AudioUiEvent {
    abstract val sequenceId: Long
    abstract val interactionId: Long
    abstract val source: String

    data class Transcript(
        override val sequenceId: Long,
        override val interactionId: Long,
        override val source: String,
        val text: String,
    ) : AudioUiEvent()

    data class Response(
        override val sequenceId: Long,
        override val interactionId: Long,
        override val source: String,
        val text: String,
    ) : AudioUiEvent()

    data class Error(
        override val sequenceId: Long,
        override val interactionId: Long,
        override val source: String,
        val message: String,
    ) : AudioUiEvent()
}

/**
 * Process-local audio UI state.
 *
 * The latest-state flow drives the Orb. A bounded, lock-ordered event log
 * preserves each transcript and response independently so concurrent voice
 * and environmental requests cannot overwrite one another before Chat sees them.
 */
object AudioUiStateStore {
    private const val MAX_RETAINED_EVENTS = 64
    private const val MAX_PENDING_INTERACTIONS = 128
    private val interactionIds = AtomicLong(0L)
    private val eventSequenceIds = AtomicLong(0L)
    private val eventLock = Any()
    private val sourceByInteraction = LinkedHashMap<Long, String>()

    private val mutable = MutableStateFlow(AudioUiState())
    val state: StateFlow<AudioUiState> = mutable.asStateFlow()

    private val mutableEvents = MutableStateFlow<List<AudioUiEvent>>(emptyList())
    val events: StateFlow<List<AudioUiEvent>> = mutableEvents.asStateFlow()

    private fun appendEventLocked(event: AudioUiEvent) {
        mutableEvents.value = (mutableEvents.value + event).takeLast(MAX_RETAINED_EVENTS)
    }

    // The cursor lives in the process-wide store, not in a Composable. Chat can
    // leave/re-enter without replaying old events, while events emitted off-screen
    // remain pending for the next Chat visit.
    private var lastConsumedEventSequence = 0L

    fun consumePendingEvents(): List<AudioUiEvent> = synchronized(eventLock) {
        val pending = mutableEvents.value.filter { it.sequenceId > lastConsumedEventSequence }
        if (pending.isNotEmpty()) {
            lastConsumedEventSequence = pending.last().sequenceId
        }
        pending
    }

    private fun rememberSourceLocked(id: Long, source: String) {
        sourceByInteraction[id] = source
        while (sourceByInteraction.size > MAX_PENDING_INTERACTIONS) {
            val oldest = sourceByInteraction.entries.firstOrNull()?.key ?: break
            sourceByInteraction.remove(oldest)
        }
    }

    fun armed() = synchronized(eventLock) {
        mutable.value = mutable.value.copy(
            mode = AudioUiMode.LISTENING,
            status = "Wake-word listener is active.",
        )
    }

    fun listening() = synchronized(eventLock) {
        mutable.value = mutable.value.copy(
            mode = AudioUiMode.LISTENING,
            status = "Wake phrase detected. Listening for your command.",
        )
    }

    fun transcript(text: String): Long = synchronized(eventLock) {
        val id = interactionIds.incrementAndGet()
        rememberSourceLocked(id, "voice")
        mutable.value = AudioUiState(
            mode = AudioUiMode.THINKING,
            status = "Processing your voice command on-device where available.",
            interactionId = id,
            transcript = text,
            response = null,
            source = "voice",
        )
        appendEventLocked(
            AudioUiEvent.Transcript(
                sequenceId = eventSequenceIds.incrementAndGet(),
                interactionId = id,
                source = "voice",
                text = text,
            )
        )
        id
    }

    fun environmentalEvent(text: String): Long = synchronized(eventLock) {
        val id = interactionIds.incrementAndGet()
        rememberSourceLocked(id, "environment")
        mutable.value = AudioUiState(
            mode = AudioUiMode.THINKING,
            status = "Environmental sound detected. Sending event context to the Master Brain.",
            interactionId = id,
            transcript = text,
            response = null,
            source = "environment",
        )
        appendEventLocked(
            AudioUiEvent.Transcript(
                sequenceId = eventSequenceIds.incrementAndGet(),
                interactionId = id,
                source = "environment",
                text = text,
            )
        )
        id
    }

    fun response(id: Long, text: String) = synchronized(eventLock) {
        if (id <= 0L) return@synchronized
        val source = sourceByInteraction.remove(id)
            ?: if (mutable.value.interactionId == id) mutable.value.source else "voice"

        // Always append the result; a newer interaction must not erase an older response.
        appendEventLocked(
            AudioUiEvent.Response(
                sequenceId = eventSequenceIds.incrementAndGet(),
                interactionId = id,
                source = source,
                text = text,
            )
        )

        if (mutable.value.interactionId == id) {
            mutable.value = mutable.value.copy(
                mode = AudioUiMode.IDLE,
                status = if (source == "voice") {
                    "Voice command processed."
                } else {
                    "Environmental sound event processed."
                },
                response = text,
            )
        }
    }

    fun thinking(message: String = "DEADSHOT is thinking.") = synchronized(eventLock) {
        mutable.value = mutable.value.copy(mode = AudioUiMode.THINKING, status = message)
    }

    /** Finish only a thinking state; preserve Always-Ready listening when requested. */
    fun thinkingFinished(
        message: String = "DEADSHOT is ready.",
        listeningAgain: Boolean = false
    ) = synchronized(eventLock) {
        if (mutable.value.mode == AudioUiMode.THINKING) {
            mutable.value = mutable.value.copy(
                mode = if (listeningAgain) AudioUiMode.LISTENING else AudioUiMode.IDLE,
                status = if (listeningAgain) "Wake-word listener is active." else message
            )
        }
    }

    fun speaking() = synchronized(eventLock) {
        mutable.value = mutable.value.copy(
            mode = AudioUiMode.SPEAKING,
            status = "DEADSHOT is speaking.",
        )
    }

    fun idle(message: String = "Audio is idle.") = synchronized(eventLock) {
        mutable.value = mutable.value.copy(mode = AudioUiMode.IDLE, status = message)
    }

    fun error(message: String) = synchronized(eventLock) {
        mutable.value = mutable.value.copy(mode = AudioUiMode.ERROR, status = message)
        appendEventLocked(
            AudioUiEvent.Error(
                sequenceId = eventSequenceIds.incrementAndGet(),
                interactionId = mutable.value.interactionId,
                source = "system",
                message = message,
            )
        )
    }
}
