package com.huijui.sunext.edition.feature.hide

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.huijui.sunext.edition.core.root.HideConfig
import com.huijui.sunext.edition.core.root.KernelHideManager
import com.huijui.sunext.edition.core.root.RootTraceCleaner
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

private data class AppEntry(val pkg: String, val label: String)

private fun loadLaunchableApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    // 本应用不能进隐藏名单：KernelPatch 的排除名单会拦掉自己的全部 SuperCall，
    // 一旦选中就再也无法撤销（自锁）。root / shell 也不该被排除。
    return runCatching {
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != context.packageName }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .map { AppEntry(it.packageName, it.loadLabel(pm).toString()) }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())
}

/**
 * 隐藏名单 + 痕迹清理。
 *
 * 视觉沿用本软件深色玻璃体系，与 APatch / FolkPatch 的功能对齐但覆盖更广：
 * 11 类检测点、每项可开关、全部可逆、隐藏名单可下发给内核隐藏 KPM。
 * 边界在原样写在页面顶部，不夸大 App 层能力。
 */
@Composable
fun HideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = AppSettings.accentColor.color

    var logs by remember { mutableStateOf(listOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf(listOf<AppEntry>()) }
    var query by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf(HideConfig.targets(context)) }
    var toggles by remember {
        mutableStateOf(HideConfig.OPTIONS.associate { it.first to HideConfig.isEnabled(context, it.first) })
    }
    var kernelStatus by remember { mutableStateOf(KernelHideManager.status(context)) }
    var kernelOpts by remember { mutableStateOf(KernelHideManager.Options()) }
    var kernelBusy by remember { mutableStateOf(false) }

    val emit: suspend (String) -> Unit = { line ->
        withContext(Dispatchers.Main.immediate) {
            logs = (logs + line).takeLast(80)
        }
    }

    LaunchedEffect(showPicker) {
        if (showPicker && apps.isEmpty()) {
            apps = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
        }
    }

    fun setTargets(next: Set<String>) {
        targets = next
        HideConfig.setTargets(context, next)
    }

    fun setToggle(key: String, value: Boolean) {
        toggles = toggles + (key to value)
        HideConfig.setEnabled(context, key, value)
    }

    fun runClean() {
        if (busy) return
        scope.launch {
            busy = true
            // 不能用 runCatching{}.onFailure{}：onFailure 是普通 lambda，
            // 调不了 suspend emit。协程内直接 try/catch。
            try {
                RootTraceCleaner.clean(context, emit)
            } catch (e: Exception) {
                emit("✘ 执行异常：${e.message}")
            }
            busy = false
        }
    }

    fun runRestore() {
        if (busy) return
        scope.launch {
            busy = true
            try {
                RootTraceCleaner.restore(context, emit)
            } catch (e: Exception) {
                emit("✘ 恢复异常：${e.message}")
            }
            busy = false
        }
    }

    fun runKernelApply() {
        if (kernelBusy) return
        scope.launch {
            kernelBusy = true
            try {
                KernelHideManager.apply(context, kernelOpts, emit)
            } catch (e: Exception) {
                emit("✘ 内核级隐藏异常：${e.message}")
            }
            kernelStatus = KernelHideManager.status(context)
            kernelBusy = false
        }
    }

    fun runKernelRestore() {
        if (kernelBusy) return
        scope.launch {
            kernelBusy = true
            try {
                KernelHideManager.restore(context, emit)
            } catch (e: Exception) {
                emit("✘ 内核还原异常：${e.message}")
            }
            kernelStatus = KernelHideManager.status(context)
            kernelBusy = false
        }
    }

    val filteredApps = remember(query, apps) {
        val q = query.trim()
        apps.filter { q.isEmpty() || it.label.contains(q, true) || it.pkg.contains(q, true) }
    }

    HuiFrostedScaffold(topBar = {
        Column {
            HuiTopBar(
                "隐藏与清理",
                modifier = Modifier.padding(horizontal = 8.dp),
                subtitle = "HIDE LIST · TRACE CLEANER",
                onBack = onBack
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
        }
    }) { topInset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = HuiSpace.screen, end = HuiSpace.screen,
                    top = topInset, bottom = HuiSpace.contentBottom
                )
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HuiSpace.m)
            ) {
                // 边界说明：必须原样展示，不能把 App 层吹成内核级隐藏
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ZakoText(
                            "隐藏能力说明",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium
                        )
                        ZakoText(
                            "两层能力：① App 层 11 类检测点（su 路径、管理器包名、KernelPatch / KPM 残留、" +
                                "修补产物、挂载点与属性特征、日志、定向应用缓存、桌面图标），全部 mv 备份、绝不 rm，可一键恢复；" +
                                "② 内核层 3 项 SuperCall 直写（排除名单 / su 路径随机化 / 收紧全放行 scontext），" +
                                "写入后逐个回读校验。比 APatch / FolkPatch 默认只做用户态隐藏更全。",
                            color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp, lineHeight = 17.sp
                        )
                        ZakoText(
                            "⚠️ 边界：kpimg 是上游 KernelPatch 的预编译二进制，syscall 45、" +
                                "内核 KPM hook 与 /data/adb/apd 都在内核态，App 层清理改不了内核特征。" +
                                "要内核级隐藏需按设备内核版本加载隐藏 KPM 并逐台真机验收。",
                            color = Color(0xFFFFB74D), fontSize = 11.sp, lineHeight = 17.sp
                        )
                    }
                }

                // 内核级隐藏：真实 SuperCall 直写，与 App 层收敛互补
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        ZakoText(
                            "内核级隐藏（SuperCall 直写）",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium
                        )
                        ZakoText(
                            "把隐藏名单写进 KernelPatch 内核排除名单（KStorage group 1），" +
                                "随机化固定的 /system/bin/kp 路径，并收紧全放行 SELinux 上下文。" +
                                "这三项都是 APatch / FolkPatch 默认没有主动开启的内核能力，" +
                                "每项写入后都会回读校验，不靠文案伪装。",
                            color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                        )
                        val kernelChannelText = if (kernelStatus.channelReady) "已认证" else "未认证"
                        val kernelPathText = kernelStatus.suPath.ifEmpty { "未读取" }
                        val kernelPathSuffix = if (kernelStatus.randomized) "（已随机化）" else ""
                        val kernelSctxText = if (kernelStatus.sctxTightened) "sctx 已收紧" else "sctx 原样"
                        ZakoText(
                            "通道：$kernelChannelText · 内核排除名单 ${kernelStatus.excludeUids.size} 项 · " +
                                "su 路径：$kernelPathText$kernelPathSuffix · $kernelSctxText",
                            color = accent, fontSize = 10.sp, lineHeight = 15.sp
                        )
                        listOf(
                            Triple<String, Boolean, (Boolean) -> Unit>(
                                "同步内核排除名单", kernelOpts.syncExclude,
                                { v -> kernelOpts = kernelOpts.copy(syncExclude = v) }
                            ),
                            Triple<String, Boolean, (Boolean) -> Unit>(
                                "随机化 su 路径", kernelOpts.randomizeSuPath,
                                { v -> kernelOpts = kernelOpts.copy(randomizeSuPath = v) }
                            ),
                            Triple<String, Boolean, (Boolean) -> Unit>(
                                "收紧全放行 scontext", kernelOpts.tightenSctx,
                                { v -> kernelOpts = kernelOpts.copy(tightenSctx = v) }
                            )
                        ).forEach { (title, checked, onChange) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ZakoText(
                                    title,
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = 12.sp, modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = checked,
                                    onCheckedChange = onChange,
                                    colors = SwitchDefaults.colors(checkedThumbColor = accent)
                                )
                            }
                        }
                        ZakoText(
                            "⚠️ 边界：syscall 45、kpimg 与 KPM hook 仍在内核态，App 改不了；" +
                                "内核特征级隐藏需按设备内核版本加载隐藏 KPM 并逐台验收。" +
                                "收紧 scontext 后若个别工具的 su 调用失效，点「还原内核设置」即可。",
                            color = Color(0xFFFFB74D), fontSize = 10.sp, lineHeight = 15.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { runKernelApply() },
                                enabled = !kernelBusy && kernelStatus.channelReady,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
                            ) {
                                ZakoText(
                                    if (kernelBusy) "处理中…" else "应用内核级隐藏",
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                                )
                            }
                            OutlinedButton(
                                onClick = { runKernelRestore() },
                                enabled = !kernelBusy && kernelStatus.channelReady,
                                modifier = Modifier.weight(1f)
                            ) {
                                ZakoText("还原内核设置", color = accent, fontSize = 12.sp)
                            }
                        }
                    }
                }

                // 隐藏名单
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZakoText(
                            "隐藏名单",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium
                        )
                        ZakoText(
                            "对这些应用执行定向检测缓存清理，并把名单下发到 " +
                                "/data/local/tmp/huijui_hide_targets，供可选的内核隐藏 KPM 消费。",
                            color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
                        )
                        ZakoText(
                            "已选择 ${targets.size} 个应用",
                            color = accent, fontSize = 12.sp
                        )
                        if (targets.isNotEmpty()) {
                            ZakoText(
                                targets.take(6).joinToString("、") +
                                    if (targets.size > 6) " …" else "",
                                color = Color.White.huiTertiary, fontSize = 10.sp, lineHeight = 15.sp
                            )
                        }
                        OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
                            ZakoText("选择应用", color = accent, fontSize = 13.sp)
                        }
                        if (targets.isNotEmpty()) {
                            TextButton(onClick = { setTargets(emptySet()) }) {
                                ZakoText("清空名单", color = Color.White.huiTertiary, fontSize = 12.sp)
                            }
                        }
                    }
                }

                // 清理项开关
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ZakoText(
                            "清理项（默认全开）",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium
                        )
                        ZakoText(
                            "默认启用全部 ${HideConfig.OPTIONS.size} 项，即最完整的覆盖面",
                            color = Color.White.huiTertiary, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        HideConfig.OPTIONS.forEach { (key, title) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                ZakoText(
                                    title,
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = toggles[key] ?: true,
                                    onCheckedChange = { setToggle(key, it) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = accent)
                                )
                            }
                        }
                    }
                }

                if (logs.isNotEmpty()) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ZakoText(
                                "执行日志",
                                color = Color.White.huiSecondary,
                                fontSize = 11.sp, fontFamily = FontFamily.Monospace
                            )
                            logs.takeLast(14).forEach { line ->
                                ZakoText(
                                    line,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 10.sp, lineHeight = 14.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(HuiSpace.s))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { runClean() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
                ) {
                    ZakoText(if (busy) "处理中…" else "一键清理", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { runRestore() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    ZakoText("一键恢复", color = accent, fontSize = 14.sp)
                }
            }
        }
    }

    if (showPicker) {
        val filtered = filteredApps
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { ZakoText("选择要隐藏 Root 的应用", color = Color.White, fontSize = 16.sp) },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { ZakoText("搜索应用名或包名", fontSize = 12.sp) }
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(filtered, key = { it.pkg }) { app ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Checkbox(
                                    checked = app.pkg in targets,
                                    onCheckedChange = { checked ->
                                        setTargets(
                                            if (checked) targets + app.pkg else targets - app.pkg
                                        )
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    ZakoText(app.label, color = Color.White, fontSize = 13.sp)
                                    ZakoText(
                                        app.pkg,
                                        color = Color.White.huiTertiary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) {
                    ZakoText("完成（${targets.size}）", color = accent, fontSize = 13.sp)
                }
            }
        )
    }
}
