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
    /** 预检或执行阶段失败（未刷写 / 刷写未确认），detail 带具体原因 */
    FAILED,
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
                    "上次刷写未生效：重启后仍是外部内核。可能未真正重启、刷错分区，" +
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

    /** 重试时只清掉可见失败态，绝不动 pending 标记（那是重启验收用的）。 */
    fun clearFailure() {
        if (_state.value.phase == IndependentPhase.FAILED) _state.value = IndependentState()
    }

    /**
     * 一键独立化主流程。返回是否刷写并校验成功；**成功不等于已经独立生效**，
     * 必须重启后由 [reconcileOnBoot] 验收。
     */
    /**
     * 任何失败都必须写进 [state]：以前只往执行日志里 append 一行，
     * 日志在长列表底部、用户不滚动就看不见，观感就是「点了没作用」。
     */
    private fun fail(why: String, backup: String = "") = reportFailure(why, backup)

    /** 供 UI 在协程异常兜底时调用，保证「点了没作用」永远变成可见错误。 */
    fun reportFailure(why: String, backup: String = "") {
        _state.value = IndependentState(IndependentPhase.FAILED, why, backup)
    }

    suspend fun install(
        context: Context,
        superKey: String,
        emit: suspend (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val key = superKey.trim()
        val keyError = SuperKeyVault.validate(key)
        if (keyError != null) {
            val why = "SuperKey 未就绪：$keyError"
            emit(why)
            fail(why)
            return@withContext false
        }

        emit("── 一键成为独立 Root 管理器 ──")
        val mode = KernelPatchBackend.currentMode()
        emit("当前内核：${mode.publicLabel}")

        // 关键前置：一键独立化必须「借当前内核的 Root」写 boot 分区。
        // 若 SuperCall 未认证，说明输入框里的密钥认不了当前跑着的
        // FolkPatch / APatch 内核（常见原因：用户填了一个准备给新内核用的
        // 新密钥，把原来能认证的旧密钥覆盖了）。这时候不能闷头往下走。
        if (mode == KernelPatchMode.OFFLINE) {
            val why = "SuperCall 未认证：请填入「当前内核」（FolkPatch / APatch）正在使用的 SuperKey，" +
                "让首页显示「工作中」后再点独立化。" +
                "不要填一个全新的密钥——它会覆盖掉能借 Root 的旧密钥。"
            emit(why)
            fail(why)
            return@withContext false
        }

        if (!RootExec.ensureRoot()) {
            val why = "当前有 SuperCall 认证但拿不到 Root 命令通道，App 无法写 boot 分区。" +
                "请确认上面的 SuperKey 可提权；或改用「选择要修补的镜像」导出后由电脑 fastboot 刷入。"
            emit(why)
            fail(why)
            return@withContext false
        }

        val resolved = KernelPatchBootPatcher.resolveBootTarget(context)
        if (resolved == null) {
            val why = "无法定位当前启动分区（boot / init_boot），已停止。请确认已取得 Root 且内核资产就绪。"
            emit(why)
            fail(why)
            return@withContext false
        }
        val blockDev = resolved.substringBefore('|')
        val kind = resolved.substringAfter('|')
        val target = if (kind == "init_boot") KernelPatchBootPatcher.BootTarget.INIT_BOOT
        else KernelPatchBootPatcher.BootTarget.BOOT
        emit("目标分区：$blockDev（${target.label}）")
        // 失败时也要能自动/手动恢复：目标分区必须在刷写之前就落盘，
        // 不能等成功后再写（成功路径下面会再写一次，无副作用）。
        prefs(context).edit()
            .putString(KEY_TARGET, "${target.label}|$blockDev")
            .commit()

        // 借当前外部内核给的 Root 写回自己的镜像：这正是「辅助器保留全部能力」
        // 的意义所在。若按上一版把外部内核能力禁掉，这条升级路径就断了。
        val derived = KernelPatchIdentity.derive(key)
        emit("写入内核的密钥：本应用专属派生值（hj1.*），APatch / FolkPatch 认证不过这份镜像")

        val result = KernelPatchBootPatcher.flash(context, derived, blockDev, target)
        if (result.log.isNotBlank()) emit("── 脚本输出 ──\n" + result.log.takeLast(1600))
        if (!result.ok || !result.writeVerified) {
            // 分区已经执行过 dd，旧文案「原厂镜像未改动」是错的。
            // 现在按脚本上报的回滚结果给结论，并把真实诊断带进 UI。
            val why = buildString {
                append("独立化未完成：${result.message}")
                if (result.diagnostic.isNotEmpty()) append("\n诊断：${result.diagnostic}")
                when (result.rollbackOk) {
                    true -> append("\n已自动恢复原厂 boot 并通过校验，可以正常重启。")
                    false -> append("\n⚠️ 自动恢复失败，请勿重启！用日志里的 STOCK_BACKUP 手动恢复。")
                    null -> append("\n未进入回滚（多为刷前预检拦截，原厂分区未被写入）；请勿重启并先核对分区内容。")
                }
            }
            emit(why)
            fail(why, result.backup?.absolutePath.orEmpty())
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
        emit("若重启后仍未显示「Root 管理器」，说明刷写未生效——用上面的原厂备份恢复即可。")
        return@withContext true
    }

    /** 由 UI 二次确认后调用，不自动执行。 */
    suspend fun reboot(emit: suspend (String) -> Unit) {
        emit("正在重启…重启后请重新打开本应用查看验收结果")
        RootExec.run("reboot", 20L)
    }

    /**
     * 把刷前备份的原厂 boot 写回分区，并回读校验。
     *
     * 这是「写后校验失败 / 自动回滚失败 / 重启验收失败」后的自救入口：
     * 旧版只丢一句「请勿重启，立即用 stock-backup.img 恢复原厂 boot」，
     * 普通用户根本不知道怎么手动 dd。这里做成 App 内一个按钮。
     *
     * 备份候选按可信度排序：stock-backup.safe.img 是第一次刷写前冻结的
     * 副本（最可信），其次 ori.img / stock-backup.img，最后是导出到 cacheDir 的副本。
     */
    suspend fun restoreStock(context: Context, emit: suspend (String) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val target = prefs(context).getString(KEY_TARGET, "").orEmpty()
            val blockDev = target.substringAfter('|', "")
            if (!blockDev.startsWith("/dev/block/")) {
                emit("没有记录上次刷写的分区路径，请改用「选择一个启动来恢复到引导分区」手动选取原厂镜像")
                return@withContext false
            }
            // prepare 只释放脚本资产、不 clean，因此不会动到已有的原厂备份
            val dir = KernelPatchBootPatcher.prepare(context) { }
                ?: File(context.filesDir, "kp")
            val candidates = listOf(
                File(dir, "stock-backup.safe.img"),
                File(dir, "ori.img"),
                File(dir, "stock-backup.img"),
                File(context.cacheDir, "HuiJuiSU-stock-backup-boot.img"),
                File(context.cacheDir, "HuiJuiSU-stock-backup-init_boot.img")
            )
            val backup = candidates.firstOrNull { it.isFile && it.length() > 4096 }
            if (backup == null) {
                emit("未找到原厂备份文件，请用「选择一个启动来恢复到引导分区」手动选取原厂 boot.img")
                return@withContext false
            }
            emit("── 恢复原厂 boot ──")
            emit("备份：${backup.absolutePath}（${backup.length()} 字节）")
            emit("目标分区：$blockDev")
            if (!RootExec.ensureRoot()) {
                emit("当前没有可用 Root，无法写回分区；请用电脑 fastboot 恢复")
                return@withContext false
            }
            val cmd = "cd '${dir.absolutePath}' && sh '${dir.absolutePath}/boot_restore.sh' " +
                "'${backup.absolutePath}' '$blockDev'"
            val r = RootExec.run(cmd, 180L)
            if (r.out.isNotBlank()) emit(r.out.takeLast(1600))
            val ok = r.ok && r.out.contains("RESTORE_OK=1")
            emit(
                if (ok) "✔ 原厂 boot 已恢复并通过摘要校验，可以正常重启"
                else "✘ 恢复未确认：请勿重启，用上面的备份路径通过 fastboot 或 root shell 手动恢复"
            )
            ok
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
