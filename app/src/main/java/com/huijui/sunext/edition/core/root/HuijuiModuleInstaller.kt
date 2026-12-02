package com.huijui.sunext.edition.core.root

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Validated input is passed to the confirmed provider's installer; no manual backend-directory writes. */
object HuijuiModuleInstaller {
    private val installMutex = Mutex()

    suspend fun installModuleStreaming(
        context: Context,
        zipUri: Uri,
        onTranslated: (FlashLogTranslator.TranslatedLine) -> Unit,
        onVolumeRequest: (String) -> Unit
    ): Boolean = installMutex.withLock {
        withContext(Dispatchers.IO) {
            var preparedZip: File? = null
            var backendStarted = false
            try {
                val manager = RootManagerDetector.detect(forceRefresh = true)
                val backend = ModuleInstallBackend.forManager(manager)
                if (backend == null) {
                    val reason = when (manager) {
                        RootManager.HUIJUI, RootManager.HUIJUI_ULTRA ->
                            "当前 HUI 后端没有可验证的模块安装协议，已阻止旧版覆盖部署；现有模块未修改"
                        RootManager.NONE -> "未检测到 Root，无法安装模块"
                        else -> "未确认受支持的模块安装后端，请先在原管理器确认 Root 授权"
                    }
                    onTranslated(FlashLogTranslator.TranslatedLine.Result(false, reason))
                    return@withContext false
                }

                onTranslated(FlashLogTranslator.TranslatedLine.Text("正在复制并校验模块安装包…"))
                val coroutineContext = currentCoroutineContext()
                val archive = withTimeoutOrNull(120_000L) {
                    val preparationContext = currentCoroutineContext()
                    runInterruptible {
                        val input = context.contentResolver.openInputStream(zipUri)
                            ?: error("无法读取所选模块文件，安装尚未开始")
                        input.use { stream ->
                            ModuleInstallArchive.prepare(stream, context.cacheDir,
                                checkCancelled = { preparationContext.ensureActive() }).also { preparedZip = it.file }
                        }
                    }
                } ?: error("读取或校验模块安装包超时，请重新选择本地文件")
                coroutineContext.ensureActive()
                onTranslated(FlashLogTranslator.TranslatedLine.Text(
                    "模块 ${archive.inspection.moduleId} 校验通过（${archive.inspection.entries} 个条目）"
                ))

                // Large input validation may outlive a provider switch. Never route a write using old evidence.
                val currentManager = RootManagerDetector.detect(forceRefresh = true)
                if (currentManager != manager) {
                    onTranslated(FlashLogTranslator.TranslatedLine.Result(false,
                        "Root 提供者已变化或无法重新确认，安装尚未开始，请重新检查"))
                    return@withContext false
                }
                onTranslated(FlashLogTranslator.TranslatedLine.Text("正在通过 ${backend.label} 安装…"))
                coroutineContext.ensureActive()
                backendStarted = true
                val result = HuijuiShell.execStreaming(
                    command = backend.command(archive.file.absolutePath),
                    timeoutMs = 5 * 60_000L
                ) { line, _ ->
                    val translated = FlashLogTranslator.translate(line) ?: return@execStreaming
                    when (translated) {
                        is FlashLogTranslator.TranslatedLine.VolumeRequest -> onVolumeRequest(translated.message)
                        else -> onTranslated(translated)
                    }
                }
                coroutineContext.ensureActive()
                if (result.isSuccess) {
                    onTranslated(FlashLogTranslator.TranslatedLine.Result(true,
                        "${backend.label} 安装命令已完成；重启后的加载状态仍需在原管理器确认"))
                    true
                } else {
                    val detail = result.err.lastOrNull()?.takeIf { it.isNotBlank() }
                        ?: result.out.lastOrNull()?.takeIf { it.isNotBlank() }
                        ?: "${backend.label} 安装命令失败"
                    onTranslated(FlashLogTranslator.TranslatedLine.Result(false,
                        "${detail.take(150)}。后端可能已修改模块，请在原管理器确认状态"))
                    false
                }
            } catch (cancelled: CancellationException) {
                // Backend changes cannot be rolled back by deleting our temporary input file.
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                val suffix = if (backendStarted) "；后端可能已修改模块，请在原管理器确认状态"
                    else "；安装尚未开始，现有模块未修改"
                onTranslated(FlashLogTranslator.TranslatedLine.Result(false,
                    "安装失败：${failure.message?.take(120) ?: "请重试"}$suffix"))
                false
            } finally {
                preparedZip?.delete()
            }
        }
    }

    // Installer interaction preserves both the Android and kernel-input event paths.
    suspend fun sendVolumeKey(confirm: Boolean): Boolean = withContext(Dispatchers.IO) {
        val keyCode = if (confirm) 24 else 25
        val evCode = if (confirm) 115 else 114
        val logical = HuijuiShell.exec("input keyevent $keyCode").isSuccess
        val devicePath = findVolumeKeyDevice()
        val hardware = if (devicePath != null) {
            val device = InstallIo.quote(devicePath)
            HuijuiShell.exec(
                "sendevent $device 1 $evCode 1 && sendevent $device 0 0 0 && " +
                    "sendevent $device 1 $evCode 0 && sendevent $device 0 0 0"
            ).isSuccess
        } else false
        logical || hardware
    }

    private suspend fun findVolumeKeyDevice(): String? {
        val result = HuijuiShell.exec("getevent -lp 2>/dev/null")
        if (!result.isSuccess) return null
        var currentDevice: String? = null
        for (line in result.out) {
            val trimmed = line.trim()
            if (trimmed.startsWith("add device")) {
                currentDevice = trimmed.substringAfter(": ").trim()
                    .takeIf { Regex("/dev/input/event[0-9]+").matches(it) }
            } else if (trimmed.contains("KEY_VOLUMEUP") || trimmed.contains("KEY_VOLUMEDOWN")) {
                if (currentDevice != null) return currentDevice
            }
        }
        return null
    }

    // Legacy API retains the same validated installation path.
    @Suppress("UNUSED_PARAMETER")
    suspend fun installModule(context: Context, zipUri: Uri, onProgress: (Int) -> Unit): Boolean =
        installModuleStreaming(context, zipUri, onTranslated = {}, onVolumeRequest = {})
}
