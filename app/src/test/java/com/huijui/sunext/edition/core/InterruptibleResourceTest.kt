package com.huijui.sunext.edition.core

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class InterruptibleResourceTest {
    private class NativeLikeRead : Closeable {
        val started = CompletableDeferred<Unit>()
        val closed = AtomicBoolean(false)
        private val released = CountDownLatch(1)
        fun read(): String {
            started.complete(Unit)
            // Model native IO that ignores Thread.interrupt; only shutdown/close wakes it.
            while (!closed.get()) {
                try { if (!released.await(5, TimeUnit.SECONDS)) throw IOException("not closed") }
                catch (_: InterruptedException) { }
            }
            throw IOException("transport closed")
        }
        override fun close() { closed.set(true); released.countDown() }
    }

    @Test fun cancellationClosesTransportAndUnblocksInterruptInsensitiveRead() = runBlocking {
        val resource = NativeLikeRead()
        val reading = async { withInterruptibleResource({ resource }) { it.read() } }
        withTimeout(2_000) { resource.started.await() }
        withTimeout(2_000) { reading.cancelAndJoin() }
        assertTrue(resource.closed.get())
        assertTrue(reading.isCancelled)
        try { reading.await(); fail("cancelled read returned normally") }
        catch (_: CancellationException) { }
    }

    @Test fun normalResultAndThrownFailureBothReleaseTheResource() = runBlocking {
        val normal = NativeLikeRead()
        assertEquals("done", withInterruptibleResource({ normal }) { "done" })
        assertTrue(normal.closed.get())
        val failed = NativeLikeRead()
        val original = IOException("failure")
        try { withInterruptibleResource({ failed }) { throw original }; fail("accepted failure") }
        catch (actual: IOException) { assertEquals(original.message, actual.message) }
        assertTrue(failed.closed.get())
    }
}
