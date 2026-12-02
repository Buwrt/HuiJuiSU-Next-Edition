package com.huijui.sunext.edition.core.root

/**
 * Compatibility facade for existing callers. Each command has its own process and deadline.
 * A hung command can no longer keep a shared shell mutex locked for every screen.
 * Never fall back to an unprivileged sh and report a root operation as successful.
 */
internal object PersistentShellSession {
    suspend fun exec(command: String, timeoutMs: Long): HuijuiShell.CommandResult {
        val start = android.os.SystemClock.elapsedRealtime()
        val result = RootExec.runWithTimeout(command, timeoutMs)
        val lines = result.out.lineSequence().filter { it.isNotEmpty() }.toList()
        return HuijuiShell.CommandResult(
            isSuccess = result.ok,
            out = lines,
            err = if (result.ok) emptyList() else lines.ifEmpty { listOf("命令失败，退出码 ${result.code}") },
            durationMs = android.os.SystemClock.elapsedRealtime() - start,
            outputComplete = result.outputComplete
        )
    }

    fun release() = RootExec.release()
}
