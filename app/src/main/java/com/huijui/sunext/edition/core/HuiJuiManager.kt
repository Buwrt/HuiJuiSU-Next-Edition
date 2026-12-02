package com.huijui.sunext.edition.core

import android.content.Context
import com.huijui.sunext.edition.core.root.HuijuiGodLoader
import com.huijui.sunext.edition.core.root.KernelVersionMatcher
import android.os.Looper
import com.huijui.sunext.edition.core.root.RootExec
import kotlinx.coroutines.runBlocking

object HuiJuiManager {
    @Volatile var lastError: String = ""
        private set

    data class KernelInfo(val kernelVersion: String, val androidKmi: String?, val fullUname: String)

    fun isHuiJuiRunning(): Boolean = HuijuiGodLoader.isKernelRunning()

    /** Synchronous legacy facade. UI callers must use a suspending RootExec API. */
    fun execRootCommand(cmd: String): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return "ERROR: 主线程不能同步执行 Root 命令"
        val result = runBlocking { RootExec.runWithTimeout(cmd, 10_000) }
        return if (result.ok) result.out else "ERROR (${result.code}): ${result.out}"
    }

    fun readKernelInfo(): KernelInfo {
        val release = KernelVersionMatcher.currentKernelRelease()
        val info = KernelVersionMatcher.getCurrentGkiInfo()
        return KernelInfo(KernelVersionMatcher.kernelFamily(release) ?: "unknown",
            info?.branch?.substringBefore('-')?.removePrefix("android"), release)
    }

    suspend fun loadKernelModule(context: Context): Boolean {
        val loaded = HuijuiGodLoader.loadLkmDirectly(context)
        lastError = HuijuiGodLoader.lastMessage
        return loaded
    }
}
