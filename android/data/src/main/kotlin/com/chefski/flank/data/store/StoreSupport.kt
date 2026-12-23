package com.chefski.flank.data.store

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Changes the state in one step and passes on what else came of it. */
internal inline fun <State, Result> MutableStateFlow<State>.change(
    transform: (State) -> Pair<State, Result>,
): Result {
    while (true) {
        val before = value
        val (after, result) = transform(before)
        if (compareAndSet(before, after)) return result
    }
}

/**
 * The outcome of [block], for a caller that is still there: once cancelled, [onCancel] puts
 * things back and the cancellation goes on.
 */
internal suspend inline fun <Value> attempt(
    onCancel: () -> Unit = {},
    block: () -> Value,
): Result<Value> {
    val result = try {
        Result.success(block())
    } catch (error: CancellationException) {
        onCancel()
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
    try {
        currentCoroutineContext().ensureActive()
    } catch (error: CancellationException) {
        onCancel()
        throw error
    }
    return result
}

/** Runs something the first time it is needed; everyone else waits for that to finish. */
internal class Once {
    private val mutex = Mutex()

    @Volatile
    private var isDone = false

    suspend fun run(block: suspend () -> Unit) {
        if (isDone) return
        mutex.withLock {
            if (!isDone) {
                block()
                isDone = true
            }
        }
    }
}
