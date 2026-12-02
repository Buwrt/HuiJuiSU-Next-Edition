package com.huijui.sunext.edition.core.root

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest

/**
 * APK-owned core resources and on-demand checks. No extracted executable, boot service,
 * polling job, package installer, kernel bypass, or module directory is required.
 * Missing or damaged resources produce a recoverable status instead of an app crash.
 */
object BuiltinCoreManager {
    const val ID = BuiltinCoreContract.ID
    const val VERSION = BuiltinCoreContract.VERSION
    enum class CapabilityState { AVAILABLE, UNAVAILABLE, UNKNOWN }
    data class Feature(val id: String, val title: String, val state: CapabilityState, val detail: String)
    data class Snapshot(
        val version: String,
        val bundled: Boolean,
        val integrityOk: Boolean,
        val recoveryMode: Boolean,
        val detail: String,
        val features: List<Feature>,
        val diagnostics: List<String>
    )
    data class ActionResult(val ok: Boolean, val message: String)

    private const val ASSET_ROOT = "hui_core"
    private const val PREFERENCES = "hui_builtin_core"
    private const val MAX_RESOURCE_BYTES = 64 * 1024
    private val runtimeLock = Mutex()
    @Volatile private var lastRuntimeAt = 0L
    @Volatile private var runtime: BuiltinCoreContract.RuntimeInventory? = null
    @Volatile private var runtimeMessage = "尚未执行授权诊断"
    @Volatile private var runtimePermission = CapabilityState.UNKNOWN

    fun setRecoveryMode(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean("recovery_mode", enabled).apply()
    }

    private fun recoveryMode(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean("recovery_mode", false)
    }.getOrDefault(true)

    suspend fun snapshot(context: Context, refreshRuntime: Boolean = false): Snapshot = withContext(Dispatchers.IO) {
        val integrity = verifyResources(context)
        val recovery = recoveryMode(context)
        if (refreshRuntime && integrity.ok && !recovery) refreshInventory()
        val inventory = runtime
        val privacy = HuiHidingManager.getStatus(context)
        val observations = mutableListOf(
            "版本：$VERSION / 内置协议 ${BuiltinCoreContract.PROTOCOL}",
            "资源：${integrity.message}",
            "运行方式：按需检查；无核心常驻进程、无定时扫描、无开机补装",
            "模块依赖：核心随 APK 发布，不依赖 /data/adb/modules 下的外置目录",
            "授权诊断：$runtimeMessage",
            "本进程路径可见：${privacy.pathVisible}；设备节点可见：${privacy.deviceVisible}",
            "本进程挂载观察：${privacy.mountVisible ?: "未知"}；模块表观察：${privacy.kernelVisible ?: "未知"}",
            "本进程不可见不能证明其他应用或设备完整性检测不可见"
        )
        if (recovery) observations += "恢复模式已开启：可读取状态；核心修改操作暂停"
        val rootState = when {
            recovery || !integrity.ok -> CapabilityState.UNAVAILABLE
            else -> runtimePermission
        }
        val wirelessDetail = when (inventory?.wirelessAdbEnabled) {
            true -> "无线调试已开启，可手动关闭并回读确认"
            false -> "无线调试已关闭"
            null -> "点击授权诊断后检查系统开关"
        }
        Snapshot(
            version = VERSION,
            bundled = true,
            integrityOk = integrity.ok,
            recoveryMode = recovery,
            detail = if (!integrity.ok) "核心资源校验失败，已降级为只读状态" else if (recovery)
                "核心恢复模式" else "核心资源就绪 · 按需运行",
            features = listOf(
                Feature("resources", "内置资源完整性", if (integrity.ok) CapabilityState.AVAILABLE else CapabilityState.UNAVAILABLE, integrity.message),
                Feature("power", "功耗策略", CapabilityState.AVAILABLE, "事件触发；不常驻、不轮询、不自动扫描应用或重装模块"),
                Feature("privacy", "隐私观察", CapabilityState.AVAILABLE, "仅检查本管理器进程的可见信息，状态未知时如实展示"),
                Feature("isolation", "内核隔离接口", CapabilityState.UNAVAILABLE, "当前 HUI LKM 未导出经过验证的隔离接口；不会把模块在线当作隐藏成功"),
                Feature("wireless_debugging", "关闭无线调试", rootState, wirelessDetail),
                Feature("zygisk", "Zygisk Next", installedState(inventory?.zygiskInstalled), installedDetail(inventory?.zygiskInstalled)),
                Feature("lsposed", "LSPosed", installedState(inventory?.lsposedInstalled), installedDetail(inventory?.lsposedInstalled)),
                Feature("hma", "HMA-OSS", installedState(inventory?.hmaInstalled), installedDetail(inventory?.hmaInstalled)),
                Feature("recovery", "故障恢复", CapabilityState.AVAILABLE, "资源故障时保持管理器可用；可恢复核心默认设置")
            ),
            diagnostics = observations
        )
    }

    private fun installedState(installed: Boolean?): CapabilityState = when (installed) {
        true -> CapabilityState.AVAILABLE
        false -> CapabilityState.UNAVAILABLE
        null -> CapabilityState.UNKNOWN
    }
    private fun installedDetail(installed: Boolean?): String = when (installed) {
        true -> "已发现启用的模块目录；运行时注入状态未验证"
        false -> "未发现启用的模块目录；核心不会自动补装"
        null -> "尚未执行授权诊断"
    }

    /** This runs only following an explicit diagnostic request, with a monotonic cooldown. */
    private suspend fun refreshInventory() = runtimeLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (lastRuntimeAt != 0L && now - lastRuntimeAt < BuiltinCoreContract.MIN_SNAPSHOT_INTERVAL_MS) return@withLock
        lastRuntimeAt = now
        val result = RootExec.runWithTimeout(INVENTORY_COMMAND, BuiltinCoreContract.SNAPSHOT_TIMEOUT_MS)
        val parsed = BuiltinCoreContract.parseRuntime(result.out)
        if (result.ok && parsed.rootConfirmed) {
            runtime = parsed
            runtimePermission = CapabilityState.AVAILABLE
            runtimeMessage = "已完成只读检查；模块目录存在仅表示已安装"
        } else if (result.code == -1) {
            runtimePermission = CapabilityState.UNKNOWN
            runtimeMessage = "授权诊断超时；上次模块目录结果仅供参考，权限状态未知"
        } else {
            runtime = null
            runtimePermission = CapabilityState.UNAVAILABLE
            runtimeMessage = "未确认 Root 授权：${result.out.takeLast(300)}"
        }
    }

    suspend fun disableWirelessAdb(context: Context): ActionResult = withContext(Dispatchers.IO) {
        if (recoveryMode(context)) return@withContext ActionResult(false, "恢复模式下暂停修改，请先退出恢复模式")
        val integrity = verifyResources(context)
        if (!integrity.ok) return@withContext ActionResult(false, integrity.message)
        val result = RootExec.runWithTimeout(
            "test \"$(id -u)\" = 0 && settings put global adb_wifi_enabled 0 && test \"$(settings get global adb_wifi_enabled)\" = 0",
            BuiltinCoreContract.SNAPSHOT_TIMEOUT_MS
        )
        if (result.ok) {
            runtime = runtime?.copy(wirelessAdbEnabled = false)
            runtimePermission = CapabilityState.AVAILABLE
            lastRuntimeAt = 0L
            ActionResult(true, "已关闭无线调试并回读确认；USB 调试设置未修改")
        } else {
            runtimePermission = if (result.code == -1) CapabilityState.UNKNOWN else CapabilityState.UNAVAILABLE
            if (result.code != -1) runtime = null
            ActionResult(false, "无线调试关闭失败或未获授权：${result.out.takeLast(500)}")
        }
    }

    suspend fun repair(context: Context): ActionResult = withContext(Dispatchers.IO) {
        val integrity = verifyResources(context)
        if (!integrity.ok) return@withContext ActionResult(false, "APK 内置资源异常，需要重新安装匹配的管理器安装包：${integrity.message}")
        val saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        if (!saved) return@withContext ActionResult(false, "无法保存核心默认设置，请检查应用存储空间")
        runtime = null
        runtimePermission = CapabilityState.UNKNOWN
        lastRuntimeAt = 0L
        runtimeMessage = "核心默认设置已恢复，等待按需诊断"
        ActionResult(true, "已恢复核心默认设置；未修改其他模块、授权或分区")
    }

    private fun verifyResources(context: Context): ActionResult = runCatching {
        val manifest = JSONObject(readAsset(context, "manifest.json").toString(Charsets.UTF_8))
        require(BuiltinCoreContract.validManifest(manifest.getString("id"), manifest.getString("version"),
            manifest.getInt("protocol"), manifest.getBoolean("builtin"))) { "内置核心身份或版本不匹配" }
        val resources = manifest.getJSONArray("resources")
        require(resources.length() == 2) { "核心资源清单不完整" }
        val seen = mutableSetOf<String>()
        for (i in 0 until resources.length()) {
            val item = resources.getJSONObject(i)
            val path = item.getString("path")
            require(BuiltinCoreContract.validResourcePath(path) && seen.add(path)) { "核心资源路径无效" }
            val bytes = readAsset(context, path)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            require(hash == item.getString("sha256")) { "$path 完整性校验失败" }
        }
        val policy = JSONObject(readAsset(context, "policy.json").toString(Charsets.UTF_8))
        require(policy.getInt("protocol") == BuiltinCoreContract.PROTOCOL && !policy.getBoolean("backgroundPolling") &&
            !policy.getBoolean("automaticPackageInstall") && !policy.getBoolean("automaticModuleInstall")) { "核心运行策略不匹配" }
        ActionResult(true, "内置清单和资源 SHA-256 校验通过")
    }.getOrElse { ActionResult(false, it.message ?: "无法读取内置资源") }

    private fun readAsset(context: Context, path: String): ByteArray = context.assets.open("$ASSET_ROOT/$path").use {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_RESOURCE_BYTES) { "核心资源超出大小上限" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    private val INVENTORY_COMMAND = """
        printf 'HUI_CORE_UID=%s\n' "${'$'}(id -u)"
        for item in ZYG:zygisksu LSP:zygisk_lsposed HMA:hma_oss_zygisk; do
            key=${'$'}{item%%:*}; module=${'$'}{item#*:}
            dir=/data/adb/modules/${'$'}module
            printf 'HUI_CORE_%s=' "${'$'}key"
            if [ -f "${'$'}dir/module.prop" ] && [ ! -f "${'$'}dir/disable" ] && [ ! -f "${'$'}dir/remove" ]; then echo 1; else echo 0; fi
        done
        printf 'HUI_CORE_WIFI_ADB=%s\n' "${'$'}(settings get global adb_wifi_enabled)"
    """.trimIndent()
}
