package com.deadshot.ai

import com.deadshot.ai.core.audio.AudioRecordOwnership
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioRecordOwnershipTest {
    @Test
    fun onlyOneRecorderMayOwnTheMicrophoneAtATime() {
        val first = AudioRecordOwnership.acquire("first-test-owner")
        try {
            assertEquals("first-test-owner", AudioRecordOwnership.currentOwner())
            assertThrows(IllegalStateException::class.java) {
                AudioRecordOwnership.acquire("second-test-owner")
            }
            assertEquals("first-test-owner", AudioRecordOwnership.currentOwner())
        } finally {
            first.close()
        }

        assertNull(AudioRecordOwnership.currentOwner())
        AudioRecordOwnership.acquire("next-owner").close()
        assertNull(AudioRecordOwnership.currentOwner())
    }

    @Test
    fun repeatedCloseDoesNotReleaseAnotherOwnersLease() {
        val first = AudioRecordOwnership.acquire("first-test-owner")
        first.close()
        first.close()

        val second = AudioRecordOwnership.acquire("second-test-owner")
        try {
            assertEquals("second-test-owner", AudioRecordOwnership.currentOwner())
        } finally {
            second.close()
        }
        assertNull(AudioRecordOwnership.currentOwner())
    }
}
