package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object HuijuiShell {
    data class CommandResult(
        val isSuccess: Boolean,
        val out: List<String>,
        val err: List<String>,
        val durationMs: Long = 0L,
        val outputComplete: Boolean = true
    )

    private data class CacheEntry(val result: CommandResult, val timestamp: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private const val CACHE_TTL_MS = 30_000L
    private const val DEFAULT_TIMEOUT_MS = 15_000L
    private const val MAX_CACHE_SIZE = 100
    private const val MAX_STREAM_LINES = 2000
    private fun monotonicMs() = System.nanoTime() / 1_000_000L

    suspend fun exec(
        command: String,
        useCache: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): CommandResult = withContext(Dispatchers.IO) {
        if (useCache) {
            cache[command]?.let { entry ->
                if (monotonicMs() - entry.timestamp < CACHE_TTL_MS) return@withContext entry.result
                cache.remove(command)
            }
        }
        val result = PersistentShellSession.exec(command, timeoutMs)
        if (useCache && result.isSuccess) {
            if (cache.size >= MAX_CACHE_SIZE) cache.clear()
            cache[command] = CacheEntry(result, monotonicMs())
        }
        result
    }

    suspend fun isRooted(): Boolean = withContext(Dispatchers.IO) {
        RootEngineVerifier.checkStatus().isWorking
    }

    suspend fun execStreaming(
        command: String,
        timeoutMs: Long = 5 * 60_000L,
        onLine: (String, Boolean) -> Unit = { _, _ -> }
    ): CommandResult = withContext(Dispatchers.IO) {
        val route = RootExec.commandFor(command)
        route.refusalReason?.let { reason ->
            return@withContext CommandResult(false, emptyList(), listOf(reason))
        }
        val result = BoundedProcessRunner.run(route.argv, timeoutMs, maxLines = MAX_STREAM_LINES, onLine = onLine)
        val out = result.stdout.lineSequence().filter { it.isNotEmpty() }.take(MAX_STREAM_LINES).toList()
        val err = result.stderr.lineSequence().filter { it.isNotEmpty() }.take(MAX_STREAM_LINES).toList() +
            listOfNotNull(result.diagnostic)
        CommandResult(result.success, out, err, result.durationMs, result.outputComplete)
    }

    suspend fun warmup() = withContext(Dispatchers.IO) {
        try { PersistentShellSession.exec("echo ready", 5_000L) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* A failed optional warmup does not establish Root state. */ }
    }

    fun release() {
        PersistentShellSession.release()
        cache.clear()
    }
}
