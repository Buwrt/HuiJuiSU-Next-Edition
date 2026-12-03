package com.huijui.sunext.edition.feature.kpm

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.KernelPatchBackend
import com.huijui.sunext.edition.core.root.KernelPatchMode
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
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
 * KPM（KernelPatch Module）管理入口。
 *
 * KPM 是加载到内核空间的内核补丁模块，通过 SuperCall 0x1020~0x1032 命令族管理，
 * 与 Magisk / KernelSU 的「系统模块」完全不同，不能放在「模块」tab 里。
 * 之前后端 [KernelPatchBackend] 已实现 loadKpm / unloadKpm / controlKpm / kpmList，
 * 但没有任何 UI 入口，用户找不到「刷写 KPM」的位置 —— 本页补上。
 *
 * 视觉沿用本软件深色玻璃体系，不照搬 APatch / FolkPatch 的浅色卡片。
 */
@Composable
fun KpmScreen(onBack: () -> Unit, onOpenKpInstall: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = AppSettings.accentColor.color

    var logs by remember { mutableStateOf(listOf<String>()) }
    var modules by remember { mutableStateOf(listOf<String>()) }
    var args by remember { mutableStateOf("") }
    var controlArgs by remember { mutableStateOf("") }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun emit(line: String) {
        logs = (logs + line).takeLast(40)
    }

    fun refreshModules() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val ready = KernelPatchBackend.isReady()
                val list = if (ready) KernelPatchBackend.kpmList() else emptyList()
                withContext(Dispatchers.Main.immediate) {
                    modules = list
                    emit(if (ready) "已刷新：${list.size} 个 KPM" else "SuperCall 未认证，无法读取 KPM 列表")
                }
            }
        }
    }

    val pickKpm = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) {
            emit("已取消选择")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            busy = true
            emit("── 开始：加载 KPM ──")
            withContext(Dispatchers.IO) {
                if (!KernelPatchBackend.isReady()) {
                    emit("SuperCall 未认证：请先在「修补 / 安装」对齐 SuperKey 并刷入内核")
                } else {
                    val file = copyKpm(context, uri)
                    if (file == null) {
                        emit("读取 .kpm 文件失败，请重新选择")
                    } else {
                        emit("已载入：${file.name}（${file.length()} 字节）")
                        val rc = KernelPatchBackend.loadKpm(file.absolutePath, args.trim())
                        emit(if (rc == 0L) "加载成功：$rc" else "内核拒绝加载（rc=$rc），请确认 KPM 与当前内核版本匹配")
                        val list = KernelPatchBackend.kpmList()
                        withContext(Dispatchers.Main.immediate) { modules = list }
                    }
                }
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refreshModules() }

    HuiFrostedScaffold(
        modifier = Modifier.padding(horizontal = 20.dp),
        topBar = { HuiTopBar(title = "KPM 管理", subtitle = "KERNELPATCH MODULE · SUPERCALL", onBack = onBack) }
    ) { topInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = topInset + 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ── 内核通道状态 ──────────────────────────────────────────
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZakoText("内核通道", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    val mode = KernelPatchBackend.currentMode()
                    ZakoText(
                        if (mode.isActive) "${mode.publicLabel} · SuperCall 已认证 · KPM 加载 / 卸载 / control 全部可用"
                        else "未认证 · SuperCall 离线，KPM 加载 / 卸载不可用",
                        color = when (mode) {
                            KernelPatchMode.MANAGER -> accent
                            KernelPatchMode.COMPANION -> Color(0xFF00E5FF)
                            KernelPatchMode.OFFLINE -> Color(0xFFFFB74D)
                        },
                        fontSize = 12.sp
                    )
                    // 来源说明：外部内核能力来自该内核，不能让用户误以为是自己的内核
                    ZakoText(
                        mode.publicBanner,
                        color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    ZakoText(
                        "KPM 是内核补丁模块，直接加载到内核空间；与「模块」tab 里的系统模块不是一回事。" +
                            "仅能加载与当前内核版本匹配的 .kpm，加载失败不会损伤已刷入的 boot。",
                        color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    if (!mode.isActive) {
                        OutlinedButton(onClick = onOpenKpInstall, modifier = Modifier.fillMaxWidth()) {
                            ZakoText("去「修补 / 安装」修补并刷入 boot", color = accent, fontSize = 13.sp)
                        }
                    }
                }
            }

            // ── 加载 KPM ─────────────────────────────────────────────
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZakoText("加载 KPM", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    ZakoText(
                        "选择本机 .kpm 文件，会先复制到应用私有目录再交给内核；可选填写加载参数。",
                        color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                    )
                    OutlinedTextField(
                        value = args,
                        onValueChange = { args = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { ZakoText("加载参数（可留空）", color = Color.White.huiTertiary, fontSize = 12.sp) }
                    )
                    Button(
                        onClick = { pickKpm.launch("*/*") },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { ZakoText(if (busy) "处理中…" else "选择 .kpm 并加载", fontSize = 14.sp) }
                }
            }

            // ── 已加载列表 ───────────────────────────────────────────
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        ZakoText("已加载 KPM（${modules.size}）", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        TextButton(onClick = { refreshModules() }, enabled = !busy) {
                            ZakoText("刷新", color = accent, fontSize = 12.sp)
                        }
                    }
                    if (modules.isEmpty()) {
                        ZakoText("当前内核没有已加载的 KPM。", color = Color.White.huiTertiary, fontSize = 12.sp)
                    } else {
                        modules.forEach { line ->
                            val name = line.substringBefore(' ').substringBefore('\t').trim()
                            if (name.isEmpty()) return@forEach
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    ZakoText(name, color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                    Row {
                                        TextButton(onClick = { selectedName = name }) {
                                            ZakoText("详情", color = accent, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = {
                                            scope.launch {
                                                busy = true
                                                withContext(Dispatchers.IO) {
                                                    val rc = KernelPatchBackend.unloadKpm(name)
                                                    emit(if (rc == 0L) "已卸载 KPM：$name" else "卸载失败（rc=$rc）：$name")
                                                    val list = KernelPatchBackend.kpmList()
                                                    withContext(Dispatchers.Main.immediate) { modules = list }
                                                }
                                                busy = false
                                            }
                                        }, enabled = !busy) {
                                            ZakoText("卸载", color = Color(0xFFFFB74D), fontSize = 11.sp)
                                        }
                                    }
                                }
                                if (selectedName == name) {
                                    val info = KernelPatchBackend.kpmInfo(name)
                                    ZakoText(
                                        info.ifBlank { "内核未返回模块信息" },
                                        color = Color.White.huiSecondary, fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        }
                    }
                    OutlinedTextField(
                        value = controlArgs,
                        onValueChange = { controlArgs = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { ZakoText("控制参数（对选中的 KPM 执行 control）", color = Color.White.huiTertiary, fontSize = 11.sp) }
                    )
                    OutlinedButton(
                        onClick = {
                            val name = selectedName
                            if (name == null) {
                                emit("请先点某个 KPM 的「详情」选中它")
                            } else {
                                scope.launch {
                                    busy = true
                                    withContext(Dispatchers.IO) {
                                        val r = KernelPatchBackend.controlKpm(name, controlArgs.trim())
                                        emit("control $name → rc=${r.rc} ${r.outMsg}")
                                    }
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && KernelPatchBackend.isReady(),
                        modifier = Modifier.fillMaxWidth()
                    ) { ZakoText("执行 control", color = accent, fontSize = 13.sp) }
                }
            }

            // ── 执行日志 ─────────────────────────────────────────────
            if (logs.isNotEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        ZakoText("执行日志", color = Color.White.huiSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        logs.takeLast(12).forEach { line ->
                            ZakoText(line, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp, lineHeight = 15.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(HuiSpace.s))
        }
    }
}

/** 把 SAF Uri 复制成应用私有目录里的真实文件；内核只能读绝对路径。 */
private fun copyKpm(context: Context, uri: Uri): File? = try {
    val dir = File(context.cacheDir, "kpm").apply { mkdirs() }
    val out = File(dir, "pending.kpm")
    val input = context.contentResolver.openInputStream(uri) ?: return null
    input.use { src -> out.outputStream().use { dst -> src.copyTo(dst) } }
    out.takeIf { it.isFile && it.length() > 0 }
} catch (_: Exception) {
    null
}
