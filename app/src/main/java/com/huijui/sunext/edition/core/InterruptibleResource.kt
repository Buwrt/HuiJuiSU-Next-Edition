package com.huijui.sunext.edition.core

import java.io.Closeable
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** Interrupting a thread alone does not unblock every native transport read.
 * Own the resource in the calling coroutine and also close it when cancelled.
 * close() must abort blocked IO; socket owners should shutdown before closing.
 */
internal suspend fun <Resource : Closeable, Value> withInterruptibleResource(
    create: () -> Resource,
    operation: (Resource) -> Value
): Value = coroutineScope {
    val resource = create()
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() }
        finally { runCatching { resource.close() } }
    }
    try { runInterruptible(Dispatchers.IO) { operation(resource) } }
    catch (failure: Exception) {
        // Closing a native transport to cancel a read can surface IOException.
        // Keep cancellation as cancellation; otherwise it can fail the parent scope.
        currentCoroutineContext().ensureActive()
        throw failure
    } finally { closer.cancel() }
}
