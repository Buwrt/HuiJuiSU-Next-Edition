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
    private val KERNEL_PATCH_MANAGERS = setOf(RootManager.HUIJUI, RootManager.HUIJUI_ULTRA)

    /**
     * 内核授权后端是否可用。
     *
     * 一份被 KernelPatch 修补过的 boot 里只有一份 kpimg 和一个 SuperKey。
     * 只要本应用用同一个 SuperKey 通过 SuperCall 认证，就能直接读写内核里
     * 那份全局 su allow list —— APatch、FolkPatch 与本应用看到的是同一份名单，
     * 不需要、也不能为三个管理器各刷一份 boot。
     */
    private fun kernelPatchPolicyAvailable(): Boolean = KernelPatchBackend.isReady()

    /** Adapter availability only; each operation still requires backend confirmation. */
    fun supportsPolicyManagement(manager: RootManager): Boolean =
        manager in MAGISK_MANAGERS ||
            (kernelPatchPolicyAvailable() && manager in KERNEL_PATCH_MANAGERS)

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

            // ---------- KernelPatch / APatch 共用的内核授权通道 ----------
            // sc_su_grant_uid / sc_su_revoke_uid 直接改内核里的 su allow list。
            // 同一份修补 boot 上 APatch、FolkPatch 与本应用读写的是同一份名单，
            // 所以这里拨开关，另两个管理器打开也会看到相同结果。
            if (kernelPatchPolicyAvailable() && manager in KERNEL_PATCH_MANAGERS) {
                val rc = if (grant) KernelPatchBackend.grant(uid) else KernelPatchBackend.revoke(uid)
                if (rc != 0L) {
                    return@withContext fail(
                        "KernelPatch 拒绝修改授权（rc=$rc）。请确认 SuperKey 与刷入 boot 时用的完全一致"
                    )
                }
                // 写入后必须回读内核名单确认，不能只信一次调用的返回码。
                val present = uid in KernelPatchBackend.suUids()
                if (present != grant) {
                    return@withContext fail("授权写入后内核回读不一致，请重新核验授权")
                }
                return@withContext true
            }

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

            // 内核名单是全局的：读到的就是 APatch / FolkPatch 看到的那一份。
            // manager 必须取本次 detect 的结果，才能与 VerifiedPolicyStore 的
            // lease.manager 对齐，否则快照会被判成「授权后端已变化」而丢弃。
            if (kernelPatchPolicyAvailable() && manager in KERNEL_PATCH_MANAGERS) {
                val packages = KernelPatchBackend.suUids().asSequence()
                    .flatMap { uid -> context.packageManager.getPackagesForUid(uid).orEmpty().asSequence() }
                    .filter { it != context.packageName }
                    .toSet()
                return@withContext RootPolicyState.Confirmed(manager, packages)
            }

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
            "KernelPatch 内核未激活或 SuperKey 不匹配。请在「修补 / 安装」填入刷入 boot 时用的同一 SuperKey，" +
                "回首页刷新后即可管理授权；这份名单与 APatch / FolkPatch 共用"
        RootManager.APATCH, RootManager.FOLKPATCH ->
            "已检测到 ${manager.displayName} 修补的内核，但当前 SuperKey 认证未通过。" +
                "填入刷入时用的同一个 SuperKey，本应用即可直接读写同一份内核授权名单，无需重刷 boot"
        RootManager.NONE, RootManager.UNKNOWN, RootManager.SHIZUKU ->
            "尚未确认可写入的 Root 授权后端；请先修补并刷入 KernelPatch 内核，或对齐 SuperKey"
        else -> "请在 ${manager.displayName} 中修改授权；本管理器未接入其授权接口"
    }

    private fun fail(message: String): Boolean {
        lastError = message.take(240)
        return false
    }
}
