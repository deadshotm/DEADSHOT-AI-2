package com.deadshot.ai.core.audio

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide exclusive lease for the physical Android microphone.
 *
 * Shared-stream Always-Ready and standalone Whisper capture are mutually
 * exclusive. The lease is acquired before AudioRecord construction and held
 * until the recorder is released, closing the race that a boolean status check
 * alone cannot prevent.
 */
internal object AudioRecordOwnership {
    private val lock = Any()
    private var activeOwner: String? = null

    fun acquire(owner: String): Lease = synchronized(lock) {
        require(owner.isNotBlank()) { "Microphone owner name must not be blank." }
        check(activeOwner == null) {
            "The microphone is already owned by '$activeOwner'. Stop that recording session before starting another."
        }
        activeOwner = owner
        Lease(owner)
    }

    internal fun currentOwner(): String? = synchronized(lock) { activeOwner }

    class Lease internal constructor(private val owner: String) : Closeable {
        private val released = AtomicBoolean(false)

        override fun close() {
            if (!released.compareAndSet(false, true)) return
            synchronized(lock) {
                check(activeOwner == owner) {
                    "Microphone ownership changed before '$owner' released its lease."
                }
                activeOwner = null
            }
        }
    }
}
