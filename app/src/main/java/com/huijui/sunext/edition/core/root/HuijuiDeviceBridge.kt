package com.huijui.sunext.edition.core.root

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only a backend-confirmed policy change may be reported as an authorization. */
object HuijuiDeviceBridge {
    @Volatile var lastError: String = ""
        private set
    private val PACKAGE_NAME = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)*$""")
    private val MAGISK_MANAGERS = setOf(
        RootManager.MAGISK, RootManager.MAGISK_WEAVEMASK, RootManager.MAGISK_KITSUNE,
        RootManager.MAGISK_ALPHA, RootManager.MAGISK_DELTA
    )

    /** Adapter availability only; each operation still requires backend confirmation. */
    fun supportsPolicyManagement(manager: RootManager): Boolean = manager in MAGISK_MANAGERS

    fun getAppUid(context: Context, packageName: String): Int = try {
        if (!PACKAGE_NAME.matches(packageName)) -1
        else context.packageManager.getApplicationInfo(packageName, 0).uid
    } catch (_: PackageManager.NameNotFoundException) { -1 }

    suspend fun grantRootToApp(context: Context, packageName: String): Boolean =
        updatePolicy(context, packageName, true)

    suspend fun revokeRootFromApp(context: Context, packageName: String): Boolean =
        updatePolicy(context, packageName, false)

    private suspend fun updatePolicy(context: Context, packageName: String, grant: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            lastError = ""
            val uid = getAppUid(context, packageName)
            if (uid < 0) return@withContext fail("应用不存在或包名无效")
            if (EnvironmentPurge.isLocked()) return@withContext fail("环境已锁定，无法修改授权")
            if (grant && CheatDetector.isForbidden(context, packageName)) {
                return@withContext fail("此应用被当前授权规则拒绝")
            }
            val manager = RootManagerDetector.detect(forceRefresh = true)
            if (manager !in MAGISK_MANAGERS) {
                return@withContext fail(unsupportedReason(manager))
            }
            // UID is an integer from PackageManager, never package text interpolated into SQL or shell.
            val sql = if (grant) {
                "INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($uid,2,0,1,1);"
            } else {
                "DELETE FROM policies WHERE uid=$uid;"
            }
            val changed = RootExec.run("magisk --sqlite \"$sql\"")
            if (!changed.ok) return@withContext fail(changed.out.trim().ifEmpty { "管理器拒绝修改授权" })
            val expected = if (grant) "policy=2" else "remaining=0"
            val verifySql = if (grant) "SELECT policy FROM policies WHERE uid=$uid;"
                else "SELECT COUNT(*) AS remaining FROM policies WHERE uid=$uid;"
            val verified = RootExec.run("magisk --sqlite \"$verifySql\"")
            if (!verified.ok || verified.out.lineSequence().none { it.trim() == expected }) {
                return@withContext fail("授权写入后校验失败，请在原管理器中确认")
            }
            true
        }

    /** A missing adapter and a failed read are distinct from a confirmed empty policy table. */
    suspend fun readPolicyState(context: Context): RootPolicyState = withContext(Dispatchers.IO) {
        try {
            val manager = RootManagerDetector.detect(forceRefresh = true)
            if (!supportsPolicyManagement(manager)) {
                return@withContext RootPolicyState.Unsupported(unsupportedReason(manager))
            }
            val result = RootExec.run(
                "magisk --sqlite \"SELECT uid FROM policies WHERE policy=2 AND (until=0 OR until>strftime('%s','now'));\""
            )
            if (!result.ok) return@withContext RootPolicyState.Failed("授权列表读取失败，请在原管理器确认 Hypriv 的权限后重试。")
            val uids = parseGrantedUidRows(result.out)
                ?: return@withContext RootPolicyState.Failed("授权列表格式异常，未使用旧名单。请在原管理器中核对。")
            val packages = uids.asSequence().flatMap { uid ->
                context.packageManager.getPackagesForUid(uid).orEmpty().asSequence()
            }.filter { it != context.packageName }.toSet()
            RootPolicyState.Confirmed(manager, packages)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            RootPolicyState.Failed("授权列表核验失败，请重试或在原管理器中查看。")
        }
    }

    private fun unsupportedReason(manager: RootManager): String = when (manager) {
        RootManager.HUIJUI, RootManager.HUIJUI_ULTRA ->
            "当前 HUI LKM 未实现应用授权接口；写入本地名单不会授予或撤销 Root"
        RootManager.NONE, RootManager.UNKNOWN, RootManager.SHIZUKU ->
            "尚未确认可写入的 Root 授权后端"
        else -> "请在 ${manager.displayName} 中修改授权；本管理器未接入其授权接口"
    }

    private fun fail(message: String): Boolean {
        lastError = message.take(240)
        return false
    }
}
