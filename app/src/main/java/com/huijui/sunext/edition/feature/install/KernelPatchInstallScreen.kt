package com.huijui.sunext.edition.feature.install

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.HuiRootStatus
import com.huijui.sunext.edition.core.root.HuijuiShell
import com.huijui.sunext.edition.core.root.IndependentInstaller
import com.huijui.sunext.edition.core.root.IndependentPhase
import com.huijui.sunext.edition.core.root.KernelPatchBootPatcher
import com.huijui.sunext.edition.core.root.KernelPatchIdentity
import com.huijui.sunext.edition.core.root.KernelPatchBackend
import com.huijui.sunext.edition.core.root.KernelPatchMode
import com.huijui.sunext.edition.core.root.RootStatusRepository
import com.huijui.sunext.edition.core.root.SuperKeyVault
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiIconBadge
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * KernelPatch 修补 / 安装入口。
 *
 * 交互对齐 APatch / FolkPatch 的「安装 → KernelPatch 修补/安装」页：
 * 单选模式 → 下一步执行；但视觉全部走 HuiJuiSU 自己的深色玻璃体系
 * （HuiFrostedScaffold + HuiTopBar + GlassCard + ZakoText），不照搬浅色 Material。
 *
 * 与真实后端的接线：
 *   · 选择镜像 / 本地 KPimg → KernelPatchBootPatcher.patch()，导出 new-boot.img
 *   · 修补并安装 / 未激活槽位 → resolveBootTarget() + flash()
 *   · 恢复引导分区 → 转交已有的「分区刷入」页，避免在这里裸写块设备
 */
private enum class KpMode { SELECT_BOOT, LOCAL_KPIMG, PATCH_AND_INSTALL, INACTIVE_SLOT, RESTORE }

/**
 * 安装页严格两阶段，视觉对齐 APatch / FolkPatch 的纯选项页：
 *  · SELECT   —— 只有 4 个单选项 + 恢复折叠组 + 底部「下一步」，没有别的东西
 *  · EXECUTE  —— 点下一步后才出现 SuperKey / 独立化 / 日志，避免首屏堆卡片
 */
private enum class InstallStage { SELECT, EXECUTE }

private data class ModeItem(
    val mode: KpMode,
    val title: String,
    val summary: String
)

@Composable
fun KernelPatchInstallScreen(
    onBack: () -> Unit,
    onOpenFlash: () -> Unit,
    onOpenKpm: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = AppSettings.accentColor.color
    val status by RootStatusRepository.status.collectAsState()
    val rooted = status is HuiRootStatus.Working
    val kpMode = KernelPatchBackend.currentMode()

    var selected by remember { mutableStateOf<KpMode?>(null) }
    var bootUri by remember { mutableStateOf<Uri?>(null) }
    var kpimgUri by remember { mutableStateOf<Uri?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var superKey by remember { mutableStateOf(SuperKeyVault.get(context).orEmpty()) }
    // 用户可能只是想把已刷入内核（APatch / FolkPatch / 本应用上次修补）的 SuperKey
    // 补进来，让 SuperCall 认证通过、首页显示「工作中」。以前只有点「下一步」
    // 才保存，改完直接返回首页不会生效；这里在后台即时持久化有效值。
    LaunchedEffect(superKey) {
        val k = superKey.trim()
        if (SuperKeyVault.validate(k) == null) {
            withContext(Dispatchers.IO) {
                // 只在 SuperCall 未认证时即时保存：帮用户补 key 让首页显示「工作中」。
                // 已认证（辅助器/管理器）时不自动覆盖——用户可能只是想给新内核
                // 换一个密钥，而当前外部内核仍靠旧密钥认证；覆盖会直接断掉
                // 「借 Root 写 boot」的通道，表现为点独立化毫无反应。
                if (KernelPatchBackend.currentMode() == KernelPatchMode.OFFLINE) {
                    SuperKeyVault.put(context, k)
                }
            }
        }
    }
    var kpExpanded by remember { mutableStateOf(true) }
    var restoreExpanded by remember { mutableStateOf(false) }
    var isRunning by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf("选择一种方式后点「下一步」。首次安装建议先「选择要修补的镜像」，导出后用 fastboot 刷回。")) }
    var slotSuffix by remember { mutableStateOf("") }
    val independentState by IndependentInstaller.state.collectAsState()
    var rebootArmed by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf(InstallStage.SELECT) }

    LaunchedEffect(Unit) {
        slotSuffix = withContext(Dispatchers.IO) {
            runCatching {
                HuijuiShell.exec("getprop ro.boot.slot_suffix", useCache = false, timeoutMs = 5_000)
                    .out.firstOrNull()?.trim().orEmpty()
            }.getOrDefault("")
        }
    }

    val pickBoot = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            bootUri = uri
            selected = KpMode.SELECT_BOOT
        }
    }
    val pickKpimg = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            kpimgUri = uri
            selected = KpMode.LOCAL_KPIMG
        }
    }
    val pickRestore = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            restoreUri = uri
            selected = KpMode.RESTORE
        }
    }

    val kpItems = listOf(
        ModeItem(KpMode.SELECT_BOOT, "选择要修补的镜像", "原厂 boot.img / init_boot.img，导出后用 fastboot 刷回"),
        ModeItem(KpMode.LOCAL_KPIMG, "使用本地补丁文件 (KPimg)", "替换内置 kpimg，再修补已选镜像"),
        ModeItem(KpMode.PATCH_AND_INSTALL, "修补并安装", "已取得 Root 时直接刷回当前启动分区"),
        ModeItem(KpMode.INACTIVE_SLOT, "安装到未激活槽位 (OTA 后)", "A/B 设备写入对侧槽位" +
            if (slotSuffix.isNotEmpty()) " · 当前 $slotSuffix" else "")
    )
    val restoreItems = listOf(
        ModeItem(KpMode.RESTORE, "选择一个启动来恢复到引导分区", "选取原厂镜像，转交分区刷入页完成写回")
    )

    // 不定义局部 suspend fun：Compose 编译器对 @Composable 内的局部函数支持有限，
    // 用 suspend lambda 同样能捕获 logs，且在所有 AGP / Compose 版本上都稳定。
    val emit: suspend (String) -> Unit = { line ->
        withContext(Dispatchers.Main.immediate) {
            logs = (logs + line).takeLast(60)
        }
    }

    fun runNext() {
        if (isRunning) return
        val mode = selected ?: return
        val key = superKey.trim()
        val keyError = SuperKeyVault.validate(key)
        if (keyError != null && mode != KpMode.RESTORE) {
            logs = (logs + "SuperKey 未就绪：$keyError").takeLast(60)
            return
        }
        if (keyError == null) SuperKeyVault.put(context, key)
        // 写入内核的是「主密钥 → 本应用专属派生值」，不是主密钥本身。
        // APatch / FolkPatch 无从得知该派生值，因此这份修补 boot 不会被它们
        // 认证、也不会与它们共用内核里的 su allow list。
        val kernelKey = if (keyError == null) KernelPatchIdentity.derive(key) else key

        scope.launch {
            isRunning = true
            emit("── 开始：${kpItems.firstOrNull { it.mode == mode }?.title
                ?: restoreItems.firstOrNull { it.mode == mode }?.title ?: "处理"} ──")
            if (mode != KpMode.RESTORE) {
                emit("密钥域：本应用专属派生密钥（hj1.*），APatch / FolkPatch 无法认证这份修补镜像")
            }
            withContext(Dispatchers.IO) {
                when (mode) {
                    KpMode.SELECT_BOOT, KpMode.LOCAL_KPIMG -> {
                        val uri = bootUri
                        if (uri == null) {
                            emit("请先点「选择要修补的镜像」选取原厂 boot / init_boot")
                        } else {
                            if (mode == KpMode.LOCAL_KPIMG) {
                                val custom = File(File(context.filesDir, "kp").apply { mkdirs() }, "kpimg.custom")
                                val ok = kpimgUri?.let { copyUri(context, it, custom) != null } ?: false
                                emit(if (ok) "已载入本地 KPimg（${custom.length()} 字节）" else "本地 KPimg 读取失败，改用内置版本")
                            }
                            val stock = copyUri(context, uri, File(context.cacheDir, "kp_stock.img"))
                            if (stock == null) {
                                emit("读取镜像失败，请重新选择文件")
                            } else {
                                val name = queryName(context, uri).orEmpty()
                                val target = if (name.contains("init_boot", true)) {
                                    KernelPatchBootPatcher.BootTarget.INIT_BOOT
                                } else {
                                    KernelPatchBootPatcher.BootTarget.BOOT
                                }
                                val result = KernelPatchBootPatcher.patch(context, kernelKey, stock, target)
                                emit(result.message)
                                if (result.log.isNotBlank()) emit("── 脚本输出 ──\n" + result.log.takeLast(1500))
                                result.patched?.let { patched ->
                                    emit("产物路径：${patched.absolutePath}（${patched.length() / 1024} KB）")
                                    runCatching { publishPatchedImage(context, patched, target.label) }
                                        .onSuccess {
                                            emit("已导出：$it")
                                            emit("请到下载目录取镜像，用 fastboot flash ${target.label} 刷入；刷前保留原厂镜像备份")
                                        }
                                        .onFailure {
                                            emit("导出失败：${it.message}")
                                            emit("修补本身已成功，镜像仍在应用内部：${patched.absolutePath}")
                                            emit("可临时用 adb pull ${patched.absolutePath} 取出；若仍失败请重新下载最新版 APK 后重试")
                                        }
                                }
                            }
                        }
                    }
                    KpMode.PATCH_AND_INSTALL, KpMode.INACTIVE_SLOT -> {
                        if (!rooted) {
                            emit("该方式需要先取得 Root；请改用「选择要修补的镜像」导出后 fastboot 刷入")
                        } else {
                            val resolved = KernelPatchBootPatcher.resolveBootTarget(context)
                            if (resolved == null) {
                                emit("无法定位当前启动分区，请确认 Root 与内核资产就绪")
                            } else {
                                var path = resolved.substringBefore('|')
                                val kind = resolved.substringAfter('|')
                                val target = if (kind == "init_boot") {
                                    KernelPatchBootPatcher.BootTarget.INIT_BOOT
                                } else {
                                    KernelPatchBootPatcher.BootTarget.BOOT
                                }
                                var canFlash = true
                                if (mode == KpMode.INACTIVE_SLOT) {
                                    val other = when (slotSuffix) {
                                        "_a" -> "_b"
                                        "_b" -> "_a"
                                        else -> ""
                                    }
                                    if (other.isEmpty() || !path.contains(slotSuffix)) {
                                        emit("无法自动定位对侧槽位，请在「分区刷入」页手动选择 boot$other / init_boot$other")
                                        withContext(Dispatchers.Main.immediate) { onOpenFlash() }
                                        canFlash = false
                                    } else {
                                        path = path.replace(slotSuffix, other)
                                        emit("目标槽位：$path")
                                    }
                                }
                                if (canFlash) {
                                    val result = KernelPatchBootPatcher.flash(context, kernelKey, path, target)
                                    emit(result.message)
                                    if (result.log.isNotBlank()) emit("── 脚本输出 ──\n" + result.log.takeLast(1500))
                                }
                            }
                        }
                    }
                    KpMode.RESTORE -> {
                        if (restoreUri == null) {
                            emit("请先选取要恢复的原厂启动镜像")
                        } else {
                            emit("已选取镜像，请在「分区刷入」页将其写入 boot / init_boot 分区")
                            withContext(Dispatchers.Main.immediate) { onOpenFlash() }
                        }
                    }
                }
            }
            isRunning = false
        }
    }

    /** 一键独立化：把「导出 → fastboot → 刷入 → 重启」四步合成 App 内流程。 */
    fun runIndependent() {
        if (isRunning) return
        val key = superKey.trim()
        val err = SuperKeyVault.validate(key)
        if (err != null) {
            val why = "SuperKey 未就绪：$err"
            logs = (logs + why).takeLast(60)
            IndependentInstaller.reportFailure(why)
            return
        }
        SuperKeyVault.put(context, key)
        IndependentInstaller.clearFailure()
        scope.launch {
            isRunning = true
            try {
                withContext(Dispatchers.IO) { IndependentInstaller.install(context, key, emit) }
            } catch (failure: Exception) {
                // 以前这里没兜底：install 一旦抛异常，协程直接崩，isRunning
                // 永远停在 true → 按钮永久禁用，之后怎么点都没反应。
                val why = "执行异常：${failure.javaClass.simpleName}: ${failure.message}"
                emit(why)
                IndependentInstaller.reportFailure(why)
            } finally {
                isRunning = false
            }
        }
    }

    /** 独立化失败后的自救：把刷前备份的原厂 boot 写回分区并回读校验。 */
    fun runRestore() {
        if (isRunning) return
        scope.launch {
            isRunning = true
            try {
                withContext(Dispatchers.IO) { IndependentInstaller.restoreStock(context, emit) }
            } catch (failure: Exception) {
                emit("恢复异常：${failure.javaClass.simpleName}: ${failure.message}")
            } finally {
                isRunning = false
            }
        }
    }

    HuiFrostedScaffold(
        topBar = {
            Column {
                HuiTopBar(
                    "安装",
                    modifier = Modifier.padding(horizontal = 8.dp),
                    subtitle = if (stage == InstallStage.SELECT) null else "KERNELPATCH · BOOT / INIT_BOOT",
                    onBack = onBack
                )
                if (isRunning) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth(),
                        color = accent
                    )
                }
            }
        }
    ) { topInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = HuiSpace.screen, end = HuiSpace.screen, top = topInset, bottom = HuiSpace.contentBottom)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HuiSpace.m)
            ) {
                if (stage == InstallStage.SELECT) {
                InstallGroup(
                    title = "KernelPatch 修补/安装",
                    subtitle = "选择一种方式，点「下一步」执行",
                    icon = Icons.Default.Build,
                    expanded = kpExpanded,
                    onToggle = { kpExpanded = !kpExpanded },
                    items = kpItems,
                    selected = selected,
                    accent = accent,
                    detail = { mode ->
                        when (mode) {
                            KpMode.SELECT_BOOT -> bootUri?.let { "已选：${queryName(context, it) ?: "镜像文件"}" }
                            KpMode.LOCAL_KPIMG -> kpimgUri?.let { "已选：${queryName(context, it) ?: "KPimg"}" }
                            else -> null
                        }
                    },
                    onSelect = { mode ->
                        selected = mode
                        when (mode) {
                            KpMode.SELECT_BOOT -> pickBoot.launch("*/*")
                            KpMode.LOCAL_KPIMG -> pickKpimg.launch("*/*")
                            KpMode.PATCH_AND_INSTALL, KpMode.INACTIVE_SLOT -> Unit
                            KpMode.RESTORE -> Unit
                        }
                    },
                    plain = true
                )

                InstallGroup(
                    title = "选择一个启动来恢复到引导分区",
                    subtitle = "写回原厂镜像 / 回滚修补",
                    icon = Icons.Default.Refresh,
                    expanded = restoreExpanded,
                    onToggle = { restoreExpanded = !restoreExpanded },
                    items = restoreItems,
                    selected = selected,
                    accent = accent,
                    detail = { mode ->
                        if (mode == KpMode.RESTORE) restoreUri?.let { "已选：${queryName(context, it) ?: "镜像文件"}" } else null
                    },
                    onSelect = { mode ->
                        selected = mode
                        if (mode == KpMode.RESTORE) pickRestore.launch("*/*")
                    },
                    plain = true
                )

                } else {
                    // 执行页：点「下一步」后才出现，首屏保持纯选项
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ZakoText(
                                "已选：" + (selected?.let { m ->
                                    kpItems.firstOrNull { it.mode == m }?.title
                                        ?: restoreItems.firstOrNull { it.mode == m }?.title
                                } ?: "未选择"),
                                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium
                            )
                            ZakoText(
                                "内核状态：" + kpMode.publicLabel +
                                    (if (kpMode == KernelPatchMode.MANAGER) " · ${kpMode.short}" else ""),
                                color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                            )
                            TextButton(onClick = { stage = InstallStage.SELECT }) {
                                ZakoText("返回重新选择", color = accent, fontSize = 12.sp)
                            }
                        }
                    }
                // ── 一键独立化：辅助器 → 独立生效的 Root 管理器 ──────────────
                if (kpMode != KernelPatchMode.MANAGER) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZakoText(
                                "一键成为独立 Root 管理器",
                                color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium
                            )
                            ZakoText(
                                "借当前已有的 Root 原地读 boot → 注入专属密钥 → 写回 → 写后校验 → 重启。" +
                                    "刷写前自动备份原厂镜像到 Download/HuiJuiSU，不需要电脑 fastboot。",
                                color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                            )
                            when (independentState.phase) {
                                IndependentPhase.SUCCESS -> ZakoText(
                                    "✔ ${independentState.detail}",
                                    color = accent, fontSize = 12.sp, lineHeight = 17.sp
                                )
                                // 预检/执行失败与重启后验收失败都要显著可见。
                                // 以前失败只往底部日志 append 一行，用户不滚动就
                                // 完全看不到，观感就是「点了没作用」。
                                IndependentPhase.FAILED -> {
                                    ZakoText(
                                        "✘ 未能开始独立化",
                                        color = Color(0xFFFFB74D), fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    ZakoText(
                                        independentState.detail,
                                        color = Color.White.copy(alpha = 0.88f),
                                        fontSize = 12.sp, lineHeight = 18.sp
                                    )
                                    if (independentState.backupPath.isNotEmpty()) {
                                        ZakoText(
                                            "原厂备份：${independentState.backupPath}",
                                            color = Color.White.huiTertiary, fontSize = 10.sp
                                        )
                                    }
                                    TextButton(onClick = { IndependentInstaller.clearFailure() }) {
                                        ZakoText("知道了，重新尝试", color = accent, fontSize = 12.sp)
                                    }
                                }
                                IndependentPhase.FAILED_EXTERNAL,
                                IndependentPhase.FAILED_OFFLINE -> {
                                    ZakoText(
                                        "✘ ${independentState.detail}",
                                        color = Color(0xFFFFB74D), fontSize = 12.sp, lineHeight = 17.sp
                                    )
                                    if (independentState.backupPath.isNotEmpty()) {
                                        ZakoText(
                                            "原厂备份：${independentState.backupPath}",
                                            color = Color.White.huiTertiary, fontSize = 10.sp
                                        )
                                    }
                                    TextButton(onClick = { IndependentInstaller.dismiss(context) }) {
                                        ZakoText("知道了，重新尝试", color = accent, fontSize = 12.sp)
                                    }
                                }
                                IndependentPhase.PENDING_REBOOT -> {
                                    ZakoText(
                                        "镜像已刷入并通过写后校验，等待重启验收",
                                        color = Color(0xFF00E5FF), fontSize = 12.sp
                                    )
                                    if (!rebootArmed) {
                                        OutlinedButton(
                                            onClick = { rebootArmed = true },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            ZakoText("立即重启", color = Color(0xFF00E5FF), fontSize = 13.sp)
                                        }
                                    } else {
                                        ZakoText(
                                            "确认重启？会立即断开当前会话；请确认原厂备份已能取到。",
                                            color = Color(0xFFFFB74D), fontSize = 11.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                rebootArmed = false
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        IndependentInstaller.reboot(emit)
                                                    }
                                                }
                                            }) {
                                                ZakoText("确认重启", color = Color.White, fontSize = 12.sp)
                                            }
                                            TextButton(onClick = { rebootArmed = false }) {
                                                ZakoText("取消", color = Color.White.huiTertiary, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                                IndependentPhase.IDLE -> {
                                    Button(
                                        onClick = { runIndependent() },
                                        enabled = !isRunning,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        ZakoText(
                                            if (isRunning) "正在执行…" else "开始独立化（自动备份 + 刷写 + 校验）",
                                            color = Color.White, fontSize = 13.sp
                                        )
                                    }
                                    // 不再因首页状态未判定为 Working 就把按钮灰掉：
                                    // 旧版这样会被系统直接吞掉点击，用户毫无反馈。
                                    // 现在点下去一定会现场检测并在这里显示原因。
                                    if (!rooted) {
                                        ZakoText(
                                            "首页状态尚未确认 Root：点上方按钮会现场检测；若确实无 Root，" +
                                                "App 写不了 boot 分区，请改用「选择要修补的镜像」导出后由电脑 fastboot 刷入。",
                                            color = Color(0xFFFFB74D), fontSize = 11.sp, lineHeight = 16.sp
                                        )
                                    }
                                }
                            }
                            // 三类失败态都给自救入口。旧版只写一句「请勿重启，
                            // 立即用 stock-backup.img 恢复」，用户根本无从下手。
                            if (independentState.phase == IndependentPhase.FAILED ||
                                independentState.phase == IndependentPhase.FAILED_EXTERNAL ||
                                independentState.phase == IndependentPhase.FAILED_OFFLINE
                            ) {
                                OutlinedButton(
                                    onClick = { runRestore() },
                                    enabled = !isRunning,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    ZakoText(
                                        if (isRunning) "正在执行…" else "恢复原厂 boot（写回刷前备份）",
                                        color = Color(0xFF00E5FF), fontSize = 12.sp
                                    )
                                }
                                ZakoText(
                                    "仅在提示「请勿重启」或重启后验收失败时使用；会写回刷前备份并回读校验，" +
                                        "日志里的 RESTORE_OK=1 才代表可以安全重启。",
                                    color = Color.White.huiTertiary, fontSize = 10.sp, lineHeight = 15.sp
                                )
                            }
                        }
                    }
                }

                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(HuiSpace.s)) {
                        ZakoText("SuperKey（首次修补必填）", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        ZakoText(
                            "8–63 位，字母 / 数字 / _ . -，禁止 su 等默认口令。主密钥加密保存在本机；" +
                                "修补时自动派生为本应用专属内核密钥（hj1.*），APatch / FolkPatch 无从得知，" +
                                "因此无法认证这份镜像、也不会共用同一份授权名单。" +
                                "若当前内核由 APatch / FolkPatch 修补，填入它们用的实际 key 会显式标注为「外部内核」。",
                            color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                        )
                        OutlinedTextField(
                            value = superKey,
                            onValueChange = { superKey = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { ZakoText("请输入自定义超级密钥", color = Color.White.huiTertiary, fontSize = 13.sp) },
                            isError = superKey.isNotEmpty() && SuperKeyVault.validate(superKey.trim()) != null
                        )
                    }
                }

                if (logs.isNotEmpty()) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ZakoText("执行日志", color = Color.White.huiSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            logs.takeLast(10).forEach { line ->
                                ZakoText(
                                    line,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
                }
                Spacer(Modifier.height(HuiSpace.s))
            }

            Button(
                onClick = {
                    if (stage == InstallStage.SELECT) stage = InstallStage.EXECUTE else runNext()
                },
                enabled = selected != null && !isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = HuiSpace.s),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
            ) {
                ZakoText(
                    when {
                        isRunning -> "处理中…"
                        stage == InstallStage.SELECT -> "下一步"
                        else -> "开始执行"
                    },
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun InstallGroup(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    items: List<ModeItem>,
    selected: KpMode?,
    accent: Color,
    detail: (KpMode) -> String?,
    onSelect: (KpMode) -> Unit,
    /** 纯选项模式：只显示标题与单选圈，不显示副标题/说明，完全对齐截图的安装页。 */
    plain: Boolean = false
) {
    GlassCard(Modifier.fillMaxWidth(), onClick = onToggle) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HuiIconBadge(icon = icon, tint = accent, size = 38.dp, iconSize = 20.dp)
            Spacer(Modifier.width(HuiSpace.m))
            Column(Modifier.weight(1f)) {
                ZakoText(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (!plain && subtitle.isNotEmpty()) {
                    ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = Color.White.huiSecondary
            )
        }
    }
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn() + expandVertically(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HuiSpace.s)) {
            items.forEach { item ->
                val isSelected = selected == item.mode
                GlassCard(
                    Modifier.fillMaxWidth(),
                    onClick = { onSelect(item.mode) },
                    contentPadding = PaddingValues(horizontal = HuiSpace.m, vertical = HuiSpace.s)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = accent,
                                unselectedColor = Color.White.huiTertiary
                            )
                        )
                        Spacer(Modifier.width(HuiSpace.s))
                        Column(Modifier.weight(1f)) {
                            ZakoText(
                                item.title,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            if (!plain) {
                                ZakoText(
                                    item.summary,
                                    color = Color.White.huiTertiary,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp
                                )
                                detail(item.mode)?.let { d ->
                                    ZakoText(d, color = accent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 把修补产物发布到用户能直接取走的位置。
 *
 * 旧实现把 filesDir/kp/new-boot.img 直接 copyTo 到 getExternalFilesDir，
 * 一旦那份产物不带读位（或属主不是本 app），打开源就 EACCES，
 * 表现为「修补全部成功、最后一行导出失败」。现在：
 *   · 源统一用 KernelPatchBootPatcher 放到 cacheDir 的副本；
 *   · Android 10+ 走 MediaStore.Downloads（分区存储下免权限、路径稳定）；
 *   · 旧版本退回应用专属下载目录；
 *   · 任何失败都把产物绝对路径打进日志，可 adb pull 兜底。
 */
private fun publishPatchedImage(context: Context, patched: File, label: String): String {
    val name = "HuiJuiSU-patched-$label-${System.currentTimeMillis()}.img"
    if (Build.VERSION.SDK_INT >= 29) return publishToDownloads(context, patched, name)
    val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
    val dir = if (base != null) File(base, "HuiJuiSU") else context.filesDir
    if (!dir.isDirectory && !dir.mkdirs()) error("无法创建导出目录：${dir.absolutePath}")
    val out = File(dir, name)
    patched.inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o, 1024 * 1024) } }
    return out.absolutePath
}

@androidx.annotation.RequiresApi(29)
private fun publishToDownloads(context: Context, patched: File, name: String): String {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/HuiJuiSU")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: error("无法在 Download/HuiJuiSU 创建输出项")
    var published = false
    try {
        val stream = resolver.openOutputStream(uri) ?: error("无法打开下载输出流")
        stream.use { o -> patched.inputStream().use { i -> i.copyTo(o, 1024 * 1024) } }
        check(resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null, null
        ) == 1) { "无法完成下载输出项" }
        published = true
        return "Download/HuiJuiSU/$name"
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}

/** 把 SAF Uri 复制成本地文件；成功返回该 File，失败返回 null。 */
private fun copyUri(context: Context, uri: Uri, dest: File): File? {
    return try {
        dest.parentFile?.mkdirs()
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { src -> dest.outputStream().use { dst -> src.copyTo(dst) } }
        dest.takeIf { it.isFile && it.length() > 0L }
    } catch (_: Exception) {
        null
    }
}

private fun queryName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
    }
}.getOrNull()
