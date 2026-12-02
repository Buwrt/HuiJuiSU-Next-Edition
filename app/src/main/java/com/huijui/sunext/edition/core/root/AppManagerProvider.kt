package com.huijui.sunext.edition.core.root

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * 🚀 App 管理提供者（冻结 / 解冻 / 系统 App 卸载 / 恢复）
 *
 * 核心操作全部走 `pm` 命令（无需各管理器私有 API）：
 *   - 冻结：pm disable-user --user 0 <pkg>
 *   - 解冻：pm enable <pkg>
 *   - 系统卸载：pm uninstall --user 0 <pkg>
 *   - 系统恢复：pm install-existing <pkg>
 *
 * 安全设计：
 *   - 系统 App 卸载仅移除"当前用户可见性"，系统分区不动，仍保留在系统中的包可尝试恢复
 *   - 所有操作走 su（跨管理器统一）
 *   - 冻结/卸载前 UI 二次确认
 *   - 禁止卸载核心系统组件（黑名单保护）
 */
object AppManagerProvider {

    data class ManagedApp(
        val packageName: String,
        val appName: String,
        val appInfo: ApplicationInfo,
        val isSystem: Boolean,
        val isDisabled: Boolean,
        val isUninstalledForUser: Boolean
    )

    data class ScanResult(
        val apps: List<ManagedApp>,
        val totalCount: Int,
        val systemCount: Int,
        val userCount: Int,
        val disabledCount: Int,
        val uninstalledForUserCount: Int
    )

    /**
     * 核心系统组件黑名单：永远禁止冻结/卸载
     *
     * 这些是系统启动、电话、短信、系统UI等核心组件，
     * 冻结或卸载会导致设备无法使用（甚至无法开机）
     */
    private val CRITICAL_PACKAGES = setOf(
        "android",
        "com.huijui.sunext.edition",       // Hypriv manager must remain available for recovery
        "com.android.launcher3",
        "com.google.android.apps.nexuslauncher",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.android.providers.settings",
        "com.android.providers.contacts",
        "com.android.providers.telephony",
        "com.android.providers.media",
        "com.android.server.telecom",
        "com.android.bluetooth",
        "com.android.nfc",
        "com.android.inputmethod.latin",
        "com.google.android.gms",           // Google Play Services（系统级依赖）
        "com.google.android.gsf",
        "com.miui.core",
        "com.miui.system",
        "com.miui.securitycenter",          // 小米安全中心（系统级权限）
        "com.miui.powerkeeper",
        "com.miui.home",                    // 小米桌面
        "com.lbe.security.miui"
    )

    /**
     * 扫描已安装应用
     *
     * @param includeSystem 是否包含系统应用（默认 true）
     */
    suspend fun scanApps(
        context: Context,
        includeSystem: Boolean = true
    ): ScanResult = withContext(Dispatchers.IO) {
        val pm = context.packageManager

        // -u includes both installed and removed packages; only the set difference
        // establishes that an app is uninstalled for user 0.
        val result = HuijuiShell.exec("""
            disabled=${'$'}(pm list packages -d --user 0) || exit 1
            known=${'$'}(pm list packages -u --user 0) || exit 1
            installed=${'$'}(pm list packages --user 0) || exit 1
            printf '%s\n' "${'$'}disabled" | sed 's/^package:/DISABLED:/'
            printf '%s\n' "${'$'}known" | sed 's/^package:/KNOWN:/'
            printf '%s\n' "${'$'}installed" | sed 's/^package:/INSTALLED:/'
        """.trimIndent())
        check(result.isSuccess) { "无法读取当前用户应用状态，请确认 Root 授权后刷新" }
        val states = parsePackageStates(result.out)
        val flags = PackageManager.GET_META_DATA or PackageManager.MATCH_UNINSTALLED_PACKAGES

        val installed = pm.getInstalledApplications(flags)
            .filter { app ->
                // 过滤条件：
                // - 有桌面入口 或 系统应用
                // - includeSystem = true 时全部显示
                val hasLauncher = pm.getLaunchIntentForPackage(app.packageName) != null
                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                shouldListApp(app.packageName, hasLauncher, isSystem, includeSystem, states)
            }
            .map { app ->
                val pkg = app.packageName
                val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                ManagedApp(
                    packageName = pkg,
                    appName = pm.getApplicationLabel(app).toString(),
                    appInfo = app,
                    isSystem = isSystem,
                    isDisabled = pkg in states.disabled,
                    isUninstalledForUser = pkg in states.uninstalled
                )
            }
            .sortedWith(
                compareByDescending<ManagedApp> { it.isDisabled || it.isUninstalledForUser }
                    .thenByDescending { it.isSystem }
                    .thenBy { it.appName.lowercase() }
            )

        ScanResult(
            apps = installed,
            totalCount = installed.size,
            systemCount = installed.count { it.isSystem },
            userCount = installed.count { !it.isSystem },
            disabledCount = installed.count { it.isDisabled },
            uninstalledForUserCount = installed.count { it.isUninstalledForUser }
        )
    }

    internal data class PackageStates(val disabled: Set<String>, val uninstalled: Set<String>)

    internal fun shouldListApp(
        packageName: String,
        hasLauncher: Boolean,
        isSystem: Boolean,
        includeSystem: Boolean,
        states: PackageStates
    ): Boolean = packageName in states.disabled || packageName in states.uninstalled ||
        hasLauncher || (includeSystem && isSystem)

    internal fun parsePackageStates(lines: List<String>): PackageStates {
        fun values(prefix: String) = lines.filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).trim() }.filter { validPackageName(it) }.toSet()
        return PackageStates(values("DISABLED:"), values("KNOWN:") - values("INSTALLED:"))
    }

    private val operationLock = Mutex()
    private val packagePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")
    internal fun validPackageName(value: String): Boolean = value.length in 1..255 && packagePattern.matches(value)
    internal enum class Operation { FREEZE, UNFREEZE, UNINSTALL, RESTORE }

    suspend fun freezeApp(packageName: String): Result<String> = mutate(packageName, Operation.FREEZE)
    suspend fun unfreezeApp(packageName: String): Result<String> = mutate(packageName, Operation.UNFREEZE)
    suspend fun uninstallSystemApp(packageName: String): Result<String> = mutate(packageName, Operation.UNINSTALL)
    suspend fun restoreSystemApp(packageName: String): Result<String> = mutate(packageName, Operation.RESTORE)

    internal suspend fun mutate(
        packageName: String,
        operation: Operation,
        executeCommand: suspend (String) -> HuijuiShell.CommandResult = { HuijuiShell.exec(it) }
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!validPackageName(packageName)) {
            return@withContext Result.failure(IllegalArgumentException("无效的应用包名"))
        }
        if (operation in setOf(Operation.FREEZE, Operation.UNINSTALL) && isCritical(packageName)) {
            return@withContext Result.failure(IllegalArgumentException("$packageName 是核心系统组件，禁止冻结或卸载"))
        }
        if (!operationLock.tryLock()) return@withContext Result.failure(IllegalStateException("已有应用操作正在执行，请稍候"))
        try {
            suspend fun packages(command: String): Set<String> {
                val result = executeCommand(command)
                check(result.isSuccess) { "应用状态读取失败，未确认操作结果，请刷新重试" }
                return result.out.filter { it.startsWith("package:") }
                    .map { it.removePrefix("package:").trim() }.toSet()
            }
            if (operation == Operation.UNINSTALL || operation == Operation.RESTORE) {
                check(packageName in packages("pm list packages -s -u --user 0")) {
                    "仅支持操作仍在系统中保留的系统应用"
                }
            }
            if (operation != Operation.RESTORE) {
                check(packageName in packages("pm list packages --user 0")) { "此应用未安装到用户 0，请先刷新列表" }
            }
            val command = when (operation) {
                Operation.FREEZE -> "pm disable-user --user 0 '$packageName'"
                Operation.UNFREEZE -> "pm enable --user 0 '$packageName'"
                Operation.UNINSTALL -> "pm uninstall --user 0 '$packageName'"
                Operation.RESTORE -> "pm install-existing --user 0 '$packageName'"
            }
            val result = executeCommand(command)
            val output = (result.out + result.err).joinToString("\n")
            check(result.isSuccess && !Regex("(?i)failure|exception|error:|unknown package").containsMatchIn(output)) {
                output.take(180).ifBlank { "操作失败，可能已部分执行，请刷新确认实际状态" }
            }
            val verified = when (operation) {
                Operation.FREEZE -> packageName in packages("pm list packages -d --user 0")
                Operation.UNFREEZE -> packageName !in packages("pm list packages -d --user 0")
                Operation.UNINSTALL -> packageName !in packages("pm list packages --user 0")
                Operation.RESTORE -> packageName in packages("pm list packages --user 0")
            }
            check(verified) { "命令已返回，但系统回读未确认变化，请刷新后重试" }
            val message = when (operation) {
                Operation.FREEZE -> "已冻结"
                Operation.UNFREEZE -> "已解冻"
                Operation.UNINSTALL -> "已从用户 0 卸载"
                Operation.RESTORE -> "已为用户 0 恢复"
            }
            Result.success("$message $packageName")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            Result.failure(exception)
        } finally {
            operationLock.unlock()
        }
    }

    /**
     * 是否核心组件（UI 层判断用）
     */
    fun isCritical(packageName: String): Boolean = packageName in CRITICAL_PACKAGES
}
