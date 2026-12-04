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


    /**
     * 内核授权后端是否可用（SuperCall 认证通过即视为可用，与设备里装了哪个
     * 管理器 App 无关 —— 授权域由「内核里的密钥」决定，不是由包名决定）。
     *
     * 一份被 KernelPatch 修补过的 boot 里只有一份 kpimg、一个 SuperKey、
     * 一份全局 su allow list。本应用修补时写入的是
     * [KernelPatchIdentity] 派生的专属密钥，APatch / FolkPatch 无法认证，
     * 因此读不到这份名单；若当前内核由外部管理器修补且用户显式填了它的 key，
     * [KernelPatchBackend.isManagedKernel] 会标出来，界面不会伪装成专属内核。
     */
    private fun kernelPatchPolicyAvailable(): Boolean = KernelPatchBackend.isReady()

    /** Adapter availability only; each operation still requires backend confirmation. */
    fun supportsPolicyManagement(manager: RootManager): Boolean =
        kernelPatchPolicyAvailable() || manager in MAGISK_MANAGERS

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

            // ---------- KernelPatch 内核授权通道 ----------
            // sc_su_grant_uid / sc_su_revoke_uid 直接改内核里的 su allow list。
            // 本应用修补的镜像烧的是专属派生密钥，其他管理器认证不过、读写不到；
            // 外部内核会进入「辅助器」形态：全部能力开放，但 UI 全程标注来源与同域限制。
            if (kernelPatchPolicyAvailable()) {
                val rc = if (grant) KernelPatchBackend.grant(uid) else KernelPatchBackend.revoke(uid)
                if (rc != 0L) {
                    // 对照 KernelPatch 0.13.9 kernel/patch/common/supercall.c：
                    // SUPERCALL_SU_GRANT_UID 在第二个 switch 直接 return call_grant_uid()，
                    // 不检查 root 身份、也不检查 is_authed；before() 闸门按 current_uid()
                    // 判定 SuperKey 认证与「应用排除名单」。所以旧提示「写白名单要求调用
                    // 线程自身是 root」「请确认镜像已 fastboot 刷入并重启」都是误导：
                    // 能走到这里 HELLO 已认证通过，镜像早就刷进去了。
                    val why = when (rc) {
                        -1L -> "-EPERM：本次写命令未通过内核 SuperCall 闸门（该线程身份被拒）。"
                        -22L -> "-EINVAL：写命令参数或密钥校验被拒。"
                        -38L -> "-ENOSYS：写命令未命中内核命令分发，通常是闸门直接放行到原 syscall。"
                        else -> "内核返回码 $rc。"
                    }
                    val w = KernelPatchBackend.lastWriteResult
                    val threadInfo = w?.diagnosis
                        ?: "未取到本次写线程诊断（可能 native 库未加载）"
                    val hint = buildString {
                        append("已认证并刷入镜像，不需要再 fastboot 刷一次。")
                        if (w != null && !w.credSwitched) {
                            append(" 本次提权后 uid 仍为 ${w.uidAfter}（未变成 0），请重试一次；")
                            append("若持续如此，说明该内核拒绝了此应用的就地提权。")
                        } else {
                            append(" 请检查「隐藏与清理」里是否把本应用自己也加进了隐藏名单")
                            append("（内核排除名单会拦掉本应用的全部 SuperCall），有则移除后重试。")
                        }
                    }
                    return@withContext fail(
                        "内核拒绝写入授权（rc=$rc / $why）\n" +
                            "$threadInfo\n" +
                            "$hint\n" +
                            "通道：${KernelPatchBackend.diagnostic()}\n" +
                            "写通道探针：${KernelPatchBackend.writeProbe()}"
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

            // manager 必须取本次 detect 的结果，才能与 VerifiedPolicyStore 的
            // lease.manager 对齐，否则快照会被判成「授权后端已变化」而丢弃。
            // 内核归属（专属 / 外部）由 RootPolicyState.detail 单独标注。
            if (kernelPatchPolicyAvailable()) {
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
            "SuperCall 未认证：请在「修补 / 安装」填入修补时用的主密钥，回首页刷新后即可管理授权。" +
                "刷入本应用修补的镜像后即为独立 Root 管理器（专属密钥隔离），APatch / FolkPatch 无法认证"
        RootManager.APATCH, RootManager.FOLKPATCH ->
            "检测到 ${manager.displayName} 修补的内核，但 SuperCall 未认证。" +
                "要成为独立 Root 管理器，请用本应用「选择要修补的镜像」重新修补并刷入 boot；" +
                "显式填入对方实际 SuperKey 则为外部内核模式（能力全部开放，但名单同域）"
        RootManager.NONE, RootManager.UNKNOWN, RootManager.SHIZUKU ->
            "尚未确认可写入的 Root 授权后端；请先修补并刷入 KernelPatch 内核，或对齐 SuperKey"
        else -> "请在 ${manager.displayName} 中修改授权；本管理器未接入其授权接口"
    }

    private fun fail(message: String): Boolean {
        // detail 会把整段展示在超级用户页，截太短会丢掉通道诊断，反而误导排查
        lastError = message.take(600)
        return false
    }
}
