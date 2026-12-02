package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Execute through a fresh HUI helper, confirmed process credentials, or explicit compatibility su. */
object RootExec {
    data class Result(
        val ok: Boolean,
        val code: Int,
        val out: String,
        val outputComplete: Boolean = true,
        val usedInProcessRoot: Boolean = false,
        val usedHuiHelper: Boolean = false,
        val huiRefusalReason: String? = null,
        /** The command could not be started at all (for example, no su binary). */
        val launchFailed: Boolean = false
    ) {
        fun contains(s: String): Boolean = out.contains(s)
    }

    /**
     * Root 内核主通道已切换为 KernelPatch（APatch 上游）：
     * 优先用 SuperKey 经 SuperCall 做应用线程原地提权，随后 fork 出的 sh
     * 子进程继承 root 凭据。HUI LKM / KSU 桥接降级为兼容回退。
     */
    fun ensureRoot(): Boolean =
        KernelPatchBackend.escalateInProcess() || HuijuiKernel.isRootNow()
    fun usingKernelChannel(): Boolean = KernelPatchBackend.isReady()

    internal data class Command(
        val argv: List<String>,
        val inProcess: Boolean,
        val huiHelper: Boolean,
        val refusalReason: String? = null
    )
    internal fun commandFor(
        cmd: String,
        route: HuiRootBackend.Route = HuiRootBackend.route(cmd),
        inProcessRoot: () -> Boolean = ::ensureRoot
    ): Command = when (route) {
        is HuiRootBackend.Route.Helper -> Command(route.argv, false, true)
        is HuiRootBackend.Route.Refused -> Command(emptyList(), false, true, route.reason)
        HuiRootBackend.Route.Compatibility -> {
            val inProcess = inProcessRoot()
            Command(listOf(if (inProcess) "sh" else "su", "-c", cmd), inProcess, false)
        }
    }

    suspend fun run(cmd: String, timeoutSec: Long = 20): Result =
        runWithTimeout(cmd, timeoutSec.coerceIn(1, 86_400) * 1_000)

    internal suspend fun runWithTimeout(cmd: String, timeoutMs: Long): Result = withContext(Dispatchers.IO) {
        val command = commandFor(cmd)
        command.refusalReason?.let { reason ->
            return@withContext Result(false, 125, reason, usedHuiHelper = true, huiRefusalReason = reason)
        }
        val result = BoundedProcessRunner.run(command.argv, timeoutMs, mergeError = true)
        val code = when {
            result.timedOut -> -1
            result.exitCode == null -> -2
            !result.outputComplete -> -3
            else -> result.exitCode
        }
        val output = listOfNotNull(result.stdout.takeIf { it.isNotEmpty() }, result.diagnostic).joinToString("\n")
        Result(
            result.success,
            code,
            output,
            result.outputComplete,
            command.inProcess,
            command.huiHelper,
            launchFailed = result.error?.startsWith("启动命令失败") == true
        )
    }

    internal fun release() = BoundedProcessRunner.releaseAll()
}
