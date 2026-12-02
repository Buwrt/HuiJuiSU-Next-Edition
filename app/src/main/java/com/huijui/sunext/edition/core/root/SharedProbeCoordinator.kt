package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Opaque permission to publish one still-current observation. */
internal class ProbeLease internal constructor()

/**
 * One shared, bounded probe per generation. Callers own only their await, not the
 * worker: cancelling one screen cannot cancel another screen's Root check.
 * Every publication and invalidation uses the same monitor, so even an old worker
 * that ignores cancellation cannot overwrite a newer generation's state.
 * Callbacks and [commit] blocks must be short and must not suspend.
 */
internal class SharedProbeCoordinator<State>(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val throttleMs: Long,
    private val current: () -> State,
    private val onStarted: () -> Unit,
    private val perform: suspend (ProbeLease) -> Unit,
    private val onFailure: (Exception) -> Unit,
    private val onCancelled: () -> Unit,
    private val onFinished: () -> Unit
) {
    private class Flight(val generation: Long) {
        val lease = ProbeLease()
        val completed = CompletableDeferred<Unit>()
        var job: Job? = null
        var finished = false
    }

    private val monitor = Any()
    private var generation = 0L
    private var active: Flight? = null
    private var lastStartedAt: Long? = null

    init { require(throttleMs >= 0) }

    suspend fun refresh(force: Boolean = false): State {
        val callerContext = currentCoroutineContext()
        callerContext.ensureActive()
        val flight = synchronized(monitor) {
            // Cancellation while waiting for the monitor must not start a new su request.
            callerContext.ensureActive()
            // Forced refresh bypasses only the completed-result throttle, never a live probe.
            active?.takeUnless { it.finished } ?: run {
                val now = clock()
                val previous = lastStartedAt
                if (!force && previous != null && now >= previous && now - previous < throttleMs) {
                    return@synchronized null
                }
                Flight(generation).also { created ->
                    active = created
                    lastStartedAt = now
                    try {
                        onStarted()
                        created.job = scope.launch {
                            val failure = try {
                                perform(created.lease)
                                null
                            } catch (failure: Throwable) {
                                failure
                            }
                            finish(created, failure)
                        }.also { job ->
                            // A cancelled scope may prevent the worker body from starting.
                            job.invokeOnCompletion { cause ->
                                finish(created, cause)
                            }
                        }
                    } catch (failure: Throwable) {
                        finish(created, failure)
                    }
                }
            }
        }
        flight?.completed?.await()
        return read(current)
    }

    /** Return false without running [publish] when its observation is obsolete. */
    fun commit(lease: ProbeLease, publish: () -> Unit): Boolean = synchronized(monitor) {
        val flight = active
        if (flight == null || flight.finished || flight.generation != generation || flight.lease !== lease) {
            false
        } else {
            publish()
            true
        }
    }

    fun <Value> read(snapshot: () -> Value): Value = synchronized(monitor) { snapshot() }

    /** Synchronous because installation callbacks must invalidate state before returning. */
    fun invalidate(onInvalidated: () -> Unit) {
        val obsolete = synchronized(monitor) {
            generation++
            val previous = active
            active = null
            lastStartedAt = null
            if (previous != null) {
                previous.finished = true
                onFinished()
            }
            try {
                onInvalidated()
            } finally {
                // Old callers receive the current state; this is not caller cancellation.
                previous?.completed?.complete(Unit)
            }
            previous
        }
        // Cancellation can run completion handlers immediately; do it outside the monitor.
        obsolete?.job?.cancel(CancellationException("Root environment invalidated"))
    }

    private fun finish(flight: Flight, failure: Throwable?) = synchronized(monitor) {
        if (flight.finished) return@synchronized
        flight.finished = true
        if (active !== flight || flight.generation != generation) {
            flight.completed.complete(Unit)
            return@synchronized
        }
        var completionFailure: Throwable? = null
        try {
            when (failure) {
                null -> Unit
                is CancellationException -> {
                    completionFailure = failure
                    onCancelled()
                }
                is Exception -> onFailure(failure)
                else -> completionFailure = failure
            }
        } catch (callbackFailure: Throwable) {
            completionFailure = callbackFailure
        } finally {
            active = null
            try {
                onFinished()
            } catch (callbackFailure: Throwable) {
                completionFailure = callbackFailure
            }
            val cause = completionFailure
            if (cause == null) flight.completed.complete(Unit)
            else flight.completed.completeExceptionally(cause)
        }
    }
}
