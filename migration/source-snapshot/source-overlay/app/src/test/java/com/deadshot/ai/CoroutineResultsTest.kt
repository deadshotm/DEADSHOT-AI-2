package com.deadshot.ai

import com.deadshot.ai.core.brain.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CoroutineResultsTest {
    @Test
    fun successfulSuspendOperationReturnsValue() = runBlocking {
        assertEquals("saved", runCatchingCancellable { "saved" }.getOrThrow())
    }

    @Test
    fun ordinaryFailureIsReturnedAsFailure() = runBlocking {
        val result = runCatchingCancellable<String> {
            throw IllegalStateException("storage unavailable")
        }
        assertTrue(result.isFailure)
        assertEquals("storage unavailable", result.exceptionOrNull()?.message)
    }

    @Test
    fun coroutineCancellationIsRethrownInsteadOfSwallowed() {
        val expected = CancellationException("owner cancelled the workflow")
        val observed = try {
            runBlocking { runCatchingCancellable<String> { throw expected } }
            null
        } catch (cancelled: CancellationException) {
            cancelled
        }
        assertSame(expected, observed)
    }
}
