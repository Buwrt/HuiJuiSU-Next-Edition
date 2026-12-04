package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom

/**
 * 内核级隐藏：把「隐藏名单」真正写进 KernelPatch 内核，而不是只清理用户态痕迹。
 *
 * 这是与 APatch / FolkPatch 默认形态拉开差距的硬功能：
 *  · **排除名单直写内核**（KStorage group 1 / SUPERCALL_KSTORAGE_WRITE）：
 *    对指定 uid 设 exclude，内核层面不再向其暴露 root 能力；写入后逐个回读校验，
 *    不靠"执行成功"四个字糊弄。App 层 RootTraceCleaner 只做用户态收敛。
 *  · **su 路径随机化**（SUPERCALL_SU_RESET_PATH）：把上游固定的
 *    /system/bin/kp 换成每次不同的 /system/bin/.hj_<随机值>，躲开"查固定路径"的检测；
 *    原路径持久化，可一键还原。
 *  · **收紧全放行 scontext**（SUPERCALL_SU_SET_ALLOW_SCTX）：清空内核里
 *    "凭 SELinux 上下文即可绕过 su 名单"的口子，缩小检测面与本地提权面；
 *    原值持久化，可一键还原。
 *
 * ⚠️ 仍然改不了的（UI 必须原样展示）：syscall 45、kpimg 本身、KPM hook
 * 都在内核态，App 不能抹掉。要内核特征级隐藏仍需按设备内核版本加载隐藏 KPM
 * 并逐台真机验收。本类不假装能做到那一步。
 */
object KernelHideManager {

    private const val PREFS = "huijui_kernel_hide_v1"
    private const val KEY_ORIGINAL_PATH = "original_su_path"
    private const val KEY_RANDOM_PATH = "random_su_path"
    private const val KEY_ORIGINAL_SCTX = "original_sctx"
    private const val KEY_APPLIED = "applied"

    private const val DEFAULT_KP_PATH = "/system/bin/kp"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class Status(
        val channelReady: Boolean,
        val applied: Boolean,
        val excludeUids: List<Int>,
        val suPath: String,
        val randomized: Boolean,
        val sctx: String,
        val sctxTightened: Boolean
    )

    fun status(context: Context): Status = runCatching {
        val ready = KernelPatchBackend.isReady()
        val path = KernelPatchBackend.suPath()
        val rand = prefs(context).getString(KEY_RANDOM_PATH, "").orEmpty()
        val sctx = KernelPatchBackend.allAllowSctx()
        Status(
            channelReady = ready,
            applied = prefs(context).getBoolean(KEY_APPLIED, false),
            excludeUids = KernelPatchBackend.listExclude(),
            suPath = path,
            randomized = rand.isNotEmpty() && path == rand,
            sctx = sctx,
            sctxTightened = sctx.isEmpty() && prefs(context).contains(KEY_ORIGINAL_SCTX)
        )
    }.getOrDefault(Status(false, false, emptyList(), "", false, "", false))

    /**
     * 包名 → uid；解析不到（未安装 / 多用户）的跳过并如实报出。
     *
     * **必须排除本应用自己的 uid**：KernelPatch 0.13.9 的 supercall before()
     * 第一道检查就是 get_ap_mod_exclude(current_uid())，一旦把自己写进
     * 内核排除名单，本应用的全部 SuperCall（含 HELLO / 读名单 / 提权）会被
     * 永久拒掉，形成自锁，连撤销都做不到。
     */
    private fun resolveUids(context: Context, pkgs: Set<String>): Pair<List<Int>, List<String>> {
        val pm = context.packageManager
        val selfUid = runCatching { android.os.Process.myUid() }.getOrDefault(-1)
        val uids = mutableListOf<Int>()
        val failed = mutableListOf<String>()
        for (pkg in pkgs) {
            val uid = runCatching {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0).uid
            }.getOrNull()
            when {
                uid == null -> failed += pkg
                uid == selfUid || uid == 0 || uid == 2000 -> {
                    // 本应用 / root / shell：写进排除名单会锁死整个 Root 通道
                    failed += "$pkg（已保护，跳过）"
                }
                else -> uids += uid
            }
        }
        return uids.distinct() to failed
    }

    private fun randomPath(): String {
        val bytes = ByteArray(8)
        SecureRandom().nextBytes(bytes)
        return "/system/bin/.hj_" + bytes.joinToString("") { "%02x".format(it) }
    }

    data class Options(
        val syncExclude: Boolean = true,
        val randomizeSuPath: Boolean = true,
        val tightenSctx: Boolean = true
    )

    /**
     * 应用内核级隐藏。所有"成功"都必须有内核回读佐证。
     * 返回是否整体成功；部分失败会逐条写入日志并明确列出。
     */
    suspend fun apply(
        context: Context,
        options: Options,
        emit: suspend (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (!KernelPatchBackend.isReady()) {
            emit("SuperCall 未认证：请先修补并刷入 boot、重启后再应用内核级隐藏")
            return@withContext false
        }
        emit("── 应用内核级隐藏（KernelPatch SuperCall 直写）──")
        emit("当前内核形态：${KernelPatchBackend.currentMode().label} · ${KernelPatchBackend.diagnostic()}")
        var failures = 0

        // ① 排除名单直写内核并逐个回读
        if (options.syncExclude) {
            val (uids, failed) = resolveUids(context, HideConfig.targets(context))
            if (failed.isNotEmpty()) emit("以下包名无法解析 uid，已跳过：${failed.joinToString("、")}")
            val existing = KernelPatchBackend.listExclude().toMutableSet()
            for (uid in uids) {
                val rc = KernelPatchBackend.setExclude(uid, true)
                val back = KernelPatchBackend.getExclude(uid)
                if (rc == 0L && back != 0) {
                    emit("✔ uid $uid 已写入内核排除名单（回读=$back）")
                } else {
                    failures++
                    emit("✘ uid $uid 写入失败：rc=$rc 回读=$back")
                }
                existing.remove(uid)
            }
            // 名单里已移除的应用，从内核同步清掉
            for (uid in existing) {
                val rc = KernelPatchBackend.setExclude(uid, false)
                if (rc == 0L) emit("✔ uid $uid 已从内核排除名单移除")
                else { failures++; emit("✘ uid $uid 移除失败：rc=$rc") }
            }
            emit("内核排除名单现有 ${KernelPatchBackend.listExclude().size} 项（隐藏名单 ${uids.size} 个应用）")
        }

        // ② su 路径随机化
        if (options.randomizeSuPath) {
            val current = KernelPatchBackend.suPath()
            val p = prefs(context)
            if (p.getString(KEY_ORIGINAL_PATH, null).isNullOrEmpty()) {
                p.edit().putString(KEY_ORIGINAL_PATH, current.ifEmpty { DEFAULT_KP_PATH }).commit()
            }
            val next = p.getString(KEY_RANDOM_PATH, "").orEmpty().ifEmpty { randomPath() }
            val rc = KernelPatchBackend.resetSuPath(next)
            val back = KernelPatchBackend.suPath()
            if (rc == 0L && back == next) {
                p.edit().putString(KEY_RANDOM_PATH, next).commit()
                emit("✔ su 路径已随机化：$current → $back（躲开固定路径检测）")
            } else {
                failures++
                emit("✘ su 路径随机化失败：rc=$rc 回读=$back（保持原路径不变）")
            }
        }

        // ③ 收紧全放行 scontext
        if (options.tightenSctx) {
            val p = prefs(context)
            val current = KernelPatchBackend.allAllowSctx()
            if (!p.contains(KEY_ORIGINAL_SCTX)) {
                p.edit().putString(KEY_ORIGINAL_SCTX, current).commit()
            }
            val rc = KernelPatchBackend.tightenSctx("")
            val back = KernelPatchBackend.allAllowSctx()
            if (rc == 0L && back.isEmpty()) {
                emit("✔ 已清空全放行 scontext（${current.ifEmpty { "原本为空" }} → 空）")
            } else {
                failures++
                emit("✘ 收紧 scontext 失败：rc=$rc 回读=$back；若部分工具 su 失效可一键恢复")
            }
        }

        val ok = failures == 0
        prefs(context).edit().putBoolean(KEY_APPLIED, true).commit()
        emit(if (ok) "✔ 内核级隐藏已生效（排除名单 / su 路径 / sctx 均有内核回读佐证）"
             else "⚠ 完成但有 $failures 项失败，请查看上面的逐条结果；可一键恢复")
        emit("边界：syscall 45 与 kpimg 内核特征仍在，需隐藏 KPM 才能处理；App 层不夸大这一点")
        return@withContext ok
    }

    /** 一键还原：排除名单清空、su 路径与 sctx 回到应用前的真实值。 */
    suspend fun restore(context: Context, emit: suspend (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        if (!KernelPatchBackend.isReady()) {
            emit("SuperCall 未认证，无法还原内核设置")
            return@withContext false
        }
        emit("── 还原内核级隐藏 ──")
        var failures = 0
        for (uid in KernelPatchBackend.listExclude()) {
            val rc = KernelPatchBackend.setExclude(uid, false)
            if (rc == 0L) emit("✔ uid $uid 已从内核排除名单移除")
            else { failures++; emit("✘ uid $uid 移除失败：rc=$rc") }
        }
        val p = prefs(context)
        val originalPath = p.getString(KEY_ORIGINAL_PATH, DEFAULT_KP_PATH).orEmpty()
        if (originalPath.isNotEmpty()) {
            val rc = KernelPatchBackend.resetSuPath(originalPath)
            val back = KernelPatchBackend.suPath()
            if (rc == 0L && back == originalPath) emit("✔ su 路径已还原：$back")
            else { failures++; emit("✘ su 路径还原失败：rc=$rc 回读=$back") }
        }
        if (p.contains(KEY_ORIGINAL_SCTX)) {
            val original = p.getString(KEY_ORIGINAL_SCTX, "").orEmpty()
            val rc = KernelPatchBackend.tightenSctx(original)
            if (rc == 0L) emit("✔ 全放行 scontext 已还原：${original.ifEmpty { "空" }}")
            else { failures++; emit("✘ scontext 还原失败：rc=$rc") }
        }
        p.edit().clear().commit()
        emit(if (failures == 0) "✔ 内核级隐藏已全部还原" else "⚠ 还原有 $failures 项失败，请查看逐条结果")
        return@withContext failures == 0
    }
}
