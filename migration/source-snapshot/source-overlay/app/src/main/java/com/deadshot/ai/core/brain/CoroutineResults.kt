package com.deadshot.ai.core.brain

import kotlinx.coroutines.CancellationException

/**
 * Converts ordinary operation failures to Result while preserving coroutine cancellation.
 *
 * Use for suspend work in UI/workflow paths. A user-requested stop or a cancelled
 * parent scope must never be downgraded to a recoverable storage/network warning.
 */
suspend fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
