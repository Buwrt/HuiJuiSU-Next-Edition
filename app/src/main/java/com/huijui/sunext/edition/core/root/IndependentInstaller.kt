package com.huijui.sunext.edition.core.root

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「辅助器 → 独立生效的 Root 管理器」的完整闭环。
 *
 * 物理事实先讲清楚：一台设备只有一个 boot 分区，App 改代码不能凭空让内核
 * 变成自己的。独立生效的唯一条件是「带本应用专属密钥的修补镜像真的写进
 * boot 分区并重启」。所以这里做的不是改状态机文案，而是把原来需要
 * 「导出 → 电脑 fastboot → 刷入 → 重启」的四步合成 App 内一键流程：
 *
 *  1. 借当前已有的 Root（哪怕来自 FolkPatch 内核）定位并读取 boot 分区；
 *  2. 脚本在刷写前强制备份原厂镜像，注入 hj1.* 专属派生密钥后 dd 写回；
 *  3. 写后比对分区头部与产物摘要，不一致就明确失败、绝不假装成功；
 *  4. 落 pending 标记并引导重启（不自动重启，避免误触变砖）；
 *  5. 下次进程启动时 [reconcileOnBoot] 读取真实内核身份验收：
 *     命中派生密钥 = 独立化成功；仍是主密钥回退 = 外部内核，明确报失败。
 *
 * 只有第 5 步判定 MANAGER，才可以说「本应用已是独立生效的 Root 管理器」。
 * 这一层绝不伪造状态，也不依赖用户手动填「我以为刷好了」。
 */
enum class IndependentPhase {
    IDLE,
    /** 镜像已刷入并校验通过，等待重启验收 */
    PENDING_REBOOT,
    /** 重启后已认证专属内核 */
    SUCCESS,
    /** 重启后仍是外部内核（辅助器） */
    FAILED_EXTERNAL,
    /** 重启后 SuperCall 完全离线 */
    FAILED_OFFLINE
}

data class IndependentState(
    val phase: IndependentPhase = IndependentPhase.IDLE,
    val detail: String = "",
    val backupPath: String = ""
)

object IndependentInstaller {

    private const val PREFS = "huijui_independent_v1"
    private const val KEY_PENDING = "pending"
    private const val KEY_BACKUP = "backup"
    private const val KEY_TARGET = "target"
    private const val KEY_TS = "ts"
    private const val KEY_RESULT = "result"

    private val _state = MutableStateFlow(IndependentState())
    val state: StateFlow<IndependentState> get() = _state

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * App 进程启动时调用（HuiApp.onCreate）。
     * 读取上次一键独立化的重启后结果，把真实身份写进 [state] 供 UI 展示。
     */
    suspend fun reconcileOnBoot(context: Context) = withContext(Dispatchers.IO) {
        val p = prefs(context)
        val backup = p.getString(KEY_BACKUP, "").orEmpty()
        if (!p.getBoolean(KEY_PENDING, false)) {
            if (p.getString(KEY_RESULT, "") == "success") {
                _state.value = IndependentState(
                    IndependentPhase.SUCCESS,
                    "已确认：当前内核由本应用独立管理（专属密钥已隔离）",
                    backup
                )
            }
            return@withContext
        }
        when (KernelPatchBackend.currentMode()) {
            KernelPatchMode.MANAGER -> {
                p.edit().putBoolean(KEY_PENDING, false).putString(KEY_RESULT, "success").commit()
                _state.value = IndependentState(
                    IndependentPhase.SUCCESS,
                    "独立化成功：重启后已认证本应用专属内核（hj1.*），APatch / FolkPatch 无法接管",
                    backup
                )
            }
            KernelPatchMode.COMPANION -> {
                p.edit().putString(KEY_RESULT, "failed_external").commit()
                _state.value = IndependentState(
                    IndependentPhase.FAILED_EXTERNAL,
                    "上次刷写未生效：重启后仍是外部内核（辅助器）。可能未真正重启、刷错分区，" +
                        "或被 AVB 回滚到旧镜像。请用原厂备份恢复后重试。",
                    backup
                )
            }
            KernelPatchMode.OFFLINE -> {
                p.edit().putString(KEY_RESULT, "failed_offline").commit()
                _state.value = IndependentState(
                    IndependentPhase.FAILED_OFFLINE,
                    "上次刷写后 SuperCall 未认证：新内核可能未正常启动或密钥未写入。" +
                        "请用原厂备份恢复 boot 后重试。",
                    backup
                )
            }
        }
    }

    /** 用户确认已知晓结果后清除提示，不改变内核形态。 */
    fun dismiss(context: Context) {
        prefs(context).edit().putBoolean(KEY_PENDING, false).commit()
        _state.value = IndependentState()
    }

    /**
     * 一键独立化主流程。返回是否刷写并校验成功；**成功不等于已经独立生效**，
     * 必须重启后由 [reconcileOnBoot] 验收。
     */
    suspend fun install(
        context: Context,
        superKey: String,
        emit: suspend (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val key = superKey.trim()
        val keyError = SuperKeyVault.validate(key)
        if (keyError != null) {
            emit("SuperKey 未就绪：$keyError")
            return@withContext false
        }

        emit("── 一键成为独立 Root 管理器 ──")
        emit("当前运行形态：${KernelPatchBackend.currentMode().label}")

        if (!RootExec.ensureRoot()) {
            emit("当前没有可用 Root，App 无法从无 Root 状态写入 boot 分区。")
            emit("请改用「选择要修补的镜像」导出后，用电脑 fastboot flash boot 刷入并重启。")
            return@withContext false
        }

        val resolved = KernelPatchBootPatcher.resolveBootTarget(context)
        if (resolved == null) {
            emit("无法定位当前启动分区（boot / init_boot），已停止")
            return@withContext false
        }
        val blockDev = resolved.substringBefore('|')
        val kind = resolved.substringAfter('|')
        val target = if (kind == "init_boot") KernelPatchBootPatcher.BootTarget.INIT_BOOT
        else KernelPatchBootPatcher.BootTarget.BOOT
        emit("目标分区：$blockDev（${target.label}）")

        // 借当前外部内核给的 Root 写回自己的镜像：这正是「辅助器保留全部能力」
        // 的意义所在。若按上一版把外部内核能力禁掉，这条升级路径就断了。
        val derived = KernelPatchIdentity.derive(key)
        emit("写入内核的密钥：本应用专属派生值（hj1.*），APatch / FolkPatch 认证不过这份镜像")

        val result = KernelPatchBootPatcher.flash(context, derived, blockDev, target)
        if (result.log.isNotBlank()) emit("── 脚本输出 ──\n" + result.log.takeLast(1600))
        if (!result.ok || !result.writeVerified) {
            emit("独立化未完成：${result.message}")
            return@withContext false
        }

        // 刷前备份导出到 Download/HuiJuiSU，用户随时能救砖
        val backupPath = result.backup?.let { f ->
            runCatching { publishBackup(context, f, "stock-${target.label}-backup-${stamp()}.img") }
                .getOrElse { f.absolutePath }
        }.orEmpty()
        if (backupPath.isNotEmpty()) {
            emit("原厂 boot 已备份：$backupPath")
        } else {
            emit("警告：原厂备份导出失败，请从日志里的 STOCK_BACKUP 路径手动取出后再重启")
        }

        prefs(context).edit()
            .putBoolean(KEY_PENDING, true)
            .putString(KEY_BACKUP, backupPath)
            .putString(KEY_TARGET, "${target.label}|$blockDev")
            .putLong(KEY_TS, System.currentTimeMillis())
            .remove(KEY_RESULT)
            .commit()
        _state.value = IndependentState(
            IndependentPhase.PENDING_REBOOT,
            "镜像已刷入并通过写后校验，重启后自动验收身份",
            backupPath
        )
        emit("✔ 镜像已写入 ${target.label} 并通过写后校验")
        emit("下一步：点「立即重启」（或手动重启）。重启后本应用会自动核验是否为独立管理器。")
        emit("若重启后仍显示「辅助器」，说明刷写未生效——用上面的原厂备份恢复即可。")
        return@withContext true
    }

    /** 由 UI 二次确认后调用，不自动执行。 */
    suspend fun reboot(emit: suspend (String) -> Unit) {
        emit("正在重启…重启后请重新打开本应用查看验收结果")
        RootExec.run("reboot", 20L)
    }

    private fun publishBackup(context: Context, src: File, name: String): String =
        if (Build.VERSION.SDK_INT >= 29) publishToDownloads(context, src, name)
        else src.absolutePath

    @androidx.annotation.RequiresApi(29)
    private fun publishToDownloads(context: Context, src: File, name: String): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/HuiJuiSU")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: return src.absolutePath
        var published = false
        return try {
            val stream = resolver.openOutputStream(uri) ?: return src.absolutePath
            stream.use { o -> src.inputStream().use { i -> i.copyTo(o, 1024 * 1024) } }
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null, null
            )
            published = true
            "Download/HuiJuiSU/$name"
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
