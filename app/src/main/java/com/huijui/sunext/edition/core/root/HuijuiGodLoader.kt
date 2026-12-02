package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** One activation path. Loading a status LKM does not grant root privileges. */
object HuijuiGodLoader {
    private val loadMutex = Mutex()
    @Volatile var lastMessage: String = ""
        private set

    fun isKernelRunning(): Boolean = runCatching {
        File("/proc/hui_heartbeat").bufferedReader().use { reader ->
            val text = StringBuilder()
            val buffer = CharArray(1_024)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                if (text.length + count > 8_192) return@use false
                text.append(buffer, 0, count)
            }
            matchesHeartbeat(text.toString(), KernelVersionMatcher.currentKernelRelease())
        }
    }.getOrDefault(false)

    /** Old modules also exposed STATUS: OK. Require our versioned protocol and running kernel. */
    internal fun matchesHeartbeat(text: String, release: String): Boolean {
        if (release.isBlank()) return false
        val fields = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val at = line.indexOf(':')
            if (at <= 0) return false
            val key = line.substring(0, at).trim()
            if (fields.put(key, line.substring(at + 1).trim()) != null) return false
        }
        return fields["STATUS"] == "OK" && fields["MODE"] == "HUI" &&
            fields["PROTOCOL"] == "1" && fields["KERNEL_RELEASE"] == release
    }

    suspend fun loadLkmDirectly(context: Context): Boolean = withContext(Dispatchers.IO) {
        loadMutex.withLock {
            if (isKernelRunning()) {
                lastMessage = "HUI 模块已加载；Root 权限独立检测"
                return@withLock true
            }
            val release = KernelVersionMatcher.currentKernelRelease()
            val pick = when (val result = InstallIo.resolveKo(context, release)) {
                is InstallIo.KoPick.Missing -> {
                    lastMessage = result.reason
                    return@withLock false
                }
                is InstallIo.KoPick.Ok -> result
            }
            if (!pick.compatible) {
                lastMessage = pick.warning ?: "模块与运行内核不匹配"
                return@withLock false
            }
            val identity = InstallIo.run("id -u", 20_000)
            if (!identity.ok || identity.output.lineSequence().none { it.trim() == "0" }) {
                lastMessage = "未获 Root 授权，无法调用 insmod。${identity.output.takeLast(1500)}"
                return@withLock false
            }
            val directory = InstallIo.run("mktemp -d /data/local/tmp/hui-lkm-XXXXXXXX", 10_000)
            val remote = directory.output.lineSequence().lastOrNull()?.trim().orEmpty()
            if (!directory.ok || !remote.matches(Regex("/data/local/tmp/hui-lkm-[A-Za-z0-9]+"))) {
                lastMessage = "无法创建加载目录：${directory.output}"
                return@withLock false
            }
            try {
                val target = "$remote/hui_all.ko"
                val staged = if (pick.localPath != null) {
                    InstallIo.run("cp ${InstallIo.quote(pick.localPath)} ${InstallIo.quote(target)} && chmod 0600 ${InstallIo.quote(target)}").ok
                } else InstallIo.stageAsset(context, "exploit/${pick.assetName}", target, "0600")
                if (!staged) {
                    lastMessage = "模块释放失败：${pick.assetName}"
                    return@withLock false
                }
                val result = InstallIo.run("insmod ${InstallIo.quote(target)}", 30_000)
                if (!result.ok) {
                    val kernelLog = InstallIo.run("dmesg | tail -n 12", 5_000).output.takeLast(3000)
                    lastMessage = "HUI 模块加载失败：${result.output.ifBlank { "内核拒绝加载" }}\n" +
                        "目标：${pick.vermagic}\n运行：$release\n$kernelLog"
                    return@withLock false
                }
                repeat(5) {
                    if (isKernelRunning()) {
                        lastMessage = "HUI 模块已加载并通过 heartbeat 验证；Root 权限独立检测"
                        return@withLock true
                    }
                    delay(100)
                }
                lastMessage = "insmod 返回成功，但未读到 HUI heartbeat，未确认激活。\n${result.output}"
                false
            } finally {
                // Only the unique, validated directory created by this invocation.
                withContext(NonCancellable) { InstallIo.run("rm -rf ${InstallIo.quote(remote)}", 5_000) }
            }
        }
    }

    suspend fun initGodMode(context: Context): String {
        loadLkmDirectly(context)
        return lastMessage
    }
}
