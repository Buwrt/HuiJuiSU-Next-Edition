package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SharedProbeCoordinatorTest {
    private class Fixture : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var now = 0L
        var state = "initial"
        var busy = false
        var starts = 0
        var finishes = 0
        var failures = 0
        var cancellations = 0
        var work: suspend (ProbeLease) -> Unit = {}
        val coordinator = SharedProbeCoordinator(
            scope = scope,
            clock = { now },
            throttleMs = 1_200L,
            current = { state },
            onStarted = { starts++; busy = true },
            perform = { work(it) },
            onFailure = { failures++; state = "failed" },
            onCancelled = { cancellations++; state = "cancelled" },
            onFinished = { finishes++; busy = false }
        )
        override fun close() { scope.cancel() }
    }

    @Test fun twentyOverlappingForcedRefreshesShareOneActualProbe() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                val release = CompletableDeferred<Unit>()
                var probes = 0
                f.work = { lease ->
                    probes++
                    release.await()
                    f.coordinator.commit(lease) { f.state = "verified" }
                }
                val callers = List(20) { async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(force = true) } }
                assertEquals(1, probes)
                assertEquals(1, f.starts)
                assertTrue(f.busy)
                release.complete(Unit)
                assertEquals(List(20) { "verified" }, callers.awaitAll())
                assertEquals(1, f.finishes)
                assertFalse(f.busy)
            }
        }
    }

    @Test fun cancellingOneWaiterDoesNotCancelSharedProbeOrOtherWaiters() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                val release = CompletableDeferred<Unit>()
                var probes = 0
                f.work = { lease ->
                    probes++
                    release.await()
                    f.coordinator.commit(lease) { f.state = "verified" }
                }
                val first = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                val second = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                first.cancel()
                first.join()
                assertTrue(f.busy)
                assertEquals(0, f.cancellations)
                release.complete(Unit)
                assertEquals("verified", second.await())
                assertEquals(1, probes)
                assertFalse(f.busy)
            }
        }
    }

    @Test fun callerCancelledBeforeEntryDoesNotStartAnIndependentWorker() = runBlocking {
        Fixture().use { f ->
            var probes = 0
            f.work = { probes++ }
            val callerJob = SupervisorJob().apply { cancel() }
            val callerScope = CoroutineScope(callerJob + Dispatchers.Unconfined)
            // UNDISPATCHED enters the body even with a pre-cancelled Job, exercising
            // the coordinator's own cancellation check before it creates a worker.
            val caller = callerScope.async(start = CoroutineStart.UNDISPATCHED) {
                f.coordinator.refresh(true)
            }
            try {
                caller.await()
                fail("Pre-cancelled caller must fail before starting a probe")
            } catch (_: CancellationException) { }
            assertEquals(0, probes)
            assertEquals(0, f.starts)
            assertEquals(0, f.finishes)
            assertEquals("initial", f.state)
            assertFalse(f.busy)
        }
    }

    @Test fun invalidationReleasesOldWaitersAndRejectsOldSuccessAndCleanup() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                val oldCleanup = CompletableDeferred<Unit>()
                val newProbe = CompletableDeferred<Unit>()
                val oldFinished = CompletableDeferred<Unit>()
                val oldCommitted = AtomicBoolean(true)
                var probes = 0
                f.work = { lease ->
                    if (++probes == 1) {
                        try { awaitCancellation() }
                        catch (_: CancellationException) {
                            withContext(NonCancellable) {
                                oldCleanup.await()
                                oldCommitted.set(f.coordinator.commit(lease) { f.state = "obsolete" })
                                oldFinished.complete(Unit)
                            }
                        }
                    } else {
                        newProbe.await()
                        f.coordinator.commit(lease) { f.state = "current" }
                    }
                }
                val first = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                f.coordinator.invalidate { f.state = "invalidated" }
                assertEquals("invalidated", first.await())
                val second = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                assertTrue(f.busy)
                oldCleanup.complete(Unit)
                oldFinished.await()
                assertFalse(oldCommitted.get())
                assertTrue("Old finally must not clear the newer probe's busy flag", f.busy)
                assertEquals("invalidated", f.state)
                newProbe.complete(Unit)
                assertEquals("current", second.await())
                assertEquals(0, f.cancellations)
                assertFalse(f.busy)
            }
        }
    }

    @Test fun obsoleteFailureCannotReplaceNewerSuccessfulObservation() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                val releaseOld = CompletableDeferred<Unit>()
                val oldExited = CompletableDeferred<Unit>()
                var probes = 0
                f.work = { lease ->
                    if (++probes == 1) {
                        try { awaitCancellation() }
                        catch (_: CancellationException) {
                            withContext(NonCancellable) {
                                releaseOld.await()
                                oldExited.complete(Unit)
                                throw IllegalStateException("obsolete failure")
                            }
                        }
                    } else f.coordinator.commit(lease) { f.state = "new success" }
                }
                val oldCaller = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                f.coordinator.invalidate { f.state = "invalidated" }
                assertEquals("invalidated", oldCaller.await())
                assertEquals("new success", f.coordinator.refresh(true))
                releaseOld.complete(Unit)
                oldExited.await()
                assertEquals("new success", f.state)
                assertEquals(0, f.failures)
                assertEquals(0, f.cancellations)
            }
        }
    }

    @Test fun throttleUsesInjectedMonotonicTimeAndForceBypassesOnlyCompletedResults() = runBlocking {
        Fixture().use { f ->
            var probes = 0
            f.work = { lease ->
                probes++
                f.coordinator.commit(lease) { f.state = "result $probes" }
            }
            assertEquals("result 1", f.coordinator.refresh())
            f.now = 1_199L
            assertEquals("result 1", f.coordinator.refresh())
            assertEquals(1, probes)
            f.now = 1_200L
            assertEquals("result 2", f.coordinator.refresh())
            assertEquals("result 3", f.coordinator.refresh(true))
            f.coordinator.invalidate { f.state = "invalidated" }
            assertEquals("result 4", f.coordinator.refresh())
        }
    }

    @Test fun currentFailurePublishesFailureClearsBusyAndAllowsRetry() = runBlocking {
        Fixture().use { f ->
            f.work = { throw IllegalStateException("probe failed") }
            assertEquals("failed", f.coordinator.refresh(true))
            assertEquals(1, f.failures)
            assertFalse(f.busy)
            f.work = { lease -> f.coordinator.commit(lease) { f.state = "recovered" } }
            assertEquals("recovered", f.coordinator.refresh(true))
            assertFalse(f.busy)
            assertEquals(2, f.finishes)
        }
    }

    @Test fun workerCancellationPropagatesWithoutLeavingBusyState() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                f.work = { awaitCancellation() }
                val caller = async(start = CoroutineStart.UNDISPATCHED) { f.coordinator.refresh(true) }
                f.scope.cancel()
                try {
                    caller.await()
                    fail("Worker cancellation must propagate")
                } catch (_: CancellationException) { }
                assertEquals(1, f.cancellations)
                assertEquals("cancelled", f.state)
                assertFalse(f.busy)
            }
        }
    }

    @Test fun scopeCancelledBeforeWorkerStartsCannotLeaveAwaitersOrBusyFlagStuck() = runBlocking {
        withTimeout(2_000L) {
            Fixture().use { f ->
                f.scope.cancel()
                try {
                    f.coordinator.refresh(true)
                    fail("Cancelled worker scope must not return a verified state")
                } catch (_: CancellationException) { }
                assertFalse(f.busy)
                assertEquals(1, f.cancellations)
                assertEquals(1, f.finishes)
            }
        }
    }

    @Test fun completedLeaseCannotPublishOutsideItsProbeLifetime() = runBlocking {
        Fixture().use { f ->
            var previous: ProbeLease? = null
            f.work = { lease -> previous = lease; f.coordinator.commit(lease) { f.state = "ready" } }
            assertEquals("ready", f.coordinator.refresh(true))
            assertFalse(f.coordinator.commit(previous!!) { f.state = "late write" })
            assertEquals("ready", f.state)
        }
    }

    @Test fun invalidationAndPublicationAreSerializedAcrossThreads() = runBlocking {
        withTimeout(15_000L) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val insideCommit = java.util.concurrent.CountDownLatch(1)
            val releaseCommit = java.util.concurrent.CountDownLatch(1)
            val invalidatorEntered = java.util.concurrent.CountDownLatch(1)
            val committed = AtomicInteger(0)
            var state = "initial"
            lateinit var coordinator: SharedProbeCoordinator<String>
            coordinator = SharedProbeCoordinator(scope, { 0L }, 0L, { state }, {}, { lease ->
                coordinator.commit(lease) {
                    insideCommit.countDown()
                    check(releaseCommit.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    state = "old result"
                    committed.incrementAndGet()
                }
            }, { throw it }, {}, {})
            try {
                val caller = async(start = CoroutineStart.UNDISPATCHED) { coordinator.refresh(true) }
                assertTrue(insideCommit.await(5, java.util.concurrent.TimeUnit.SECONDS))
                val invalidator = Thread {
                    invalidatorEntered.countDown()
                    coordinator.invalidate { state = "invalidated" }
                }.apply { start() }
                assertTrue(invalidatorEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                releaseCommit.countDown()
                invalidator.join(5_000L)
                assertFalse(invalidator.isAlive)
                caller.await()
                assertEquals(1, committed.get())
                assertEquals("invalidated", coordinator.read { state })
            } finally {
                releaseCommit.countDown()
                scope.cancel()
            }
        }
    }
}
