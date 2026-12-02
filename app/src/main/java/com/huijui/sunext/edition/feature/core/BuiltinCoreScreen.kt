package com.huijui.sunext.edition.feature.core

import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import com.huijui.sunext.edition.core.root.BuiltinCoreManager
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CoreColors(val accent: Color, val base: Color, val glow: Color)
private fun coreColors(palette: String) = when (palette) {
    "glacier" -> CoreColors(Color(0xFF79E3E8), Color(0xFF071A20), Color(0xFF173B46))
    "rose" -> CoreColors(Color(0xFFF7B9D0), Color(0xFF20101F), Color(0xFF432841))
    else -> CoreColors(Color(0xFFB7C2FF), Color(0xFF0C1125), Color(0xFF253054))
}

/** First-party module UI with its own persistent appearance and bounded user-triggered actions. */
@Composable
fun BuiltinCoreScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var appearance by remember { mutableStateOf(CoreAppearanceStore.load(context)) }
    var appearanceDirty by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<BuiltinCoreManager.Snapshot?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmAdb by remember { mutableStateOf(false) }
    val colors = coreColors(appearance.palette)

    fun savePendingAppearance() {
        if (appearanceDirty) {
            CoreAppearanceStore.save(context, appearance)
            appearanceDirty = false
        }
    }
    // A cancelled slider gesture does not invoke onValueChangeFinished.
    // Save its latest value when leaving the tab, page, or foreground.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(context, lifecycleOwner, tab) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) savePendingAppearance()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            savePendingAppearance()
        }
    }

    suspend fun refresh(runtime: Boolean) {
        snapshot = BuiltinCoreManager.snapshot(context, refreshRuntime = runtime)
    }
    fun action(block: suspend () -> String) {
        if (busy) return
        savePendingAppearance()
        busy = true
        scope.launch {
            try {
                feedback = block()
                refresh(false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                feedback = failure.message ?: "操作未完成，请重试"
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) {
        try { refresh(false) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { feedback = "核心信息读取失败：${failure.message}" }
    }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) action {
            val imported = CoreAppearanceStore.importWallpaper(context, uri, appearance)
            imported.appearance?.let { appearance = it }
            imported.message
        }
    }
    val wallpaper = remember(appearance.wallpaperName) {
        runCatching { CoreAppearanceStore.wallpaperFile(context, appearance) }.getOrNull()
    }
    val diagnostics = buildString {
        appendLine("HUI Core v2.0Plus")
        snapshot?.let { state ->
            appendLine("Bundled: ${state.bundled}; integrity: ${state.integrityOk}; recovery: ${state.recoveryMode}")
            appendLine(state.detail)
            state.features.forEach { appendLine("${it.title}: ${it.state} · ${it.detail}") }
            state.diagnostics.forEach { appendLine(it) }
        } ?: appendLine("状态尚未读取")
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.glow, colors.base)))) {
        if (wallpaper != null) {
            AsyncImage(
                model = wallpaper, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(
                    if (Build.VERSION.SDK_INT >= 31 && appearance.blurDp > 0f) Modifier.blur(appearance.blurDp.dp) else Modifier
                )
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = appearance.dim)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.base.copy(alpha = 0.2f), colors.base.copy(alpha = 0.7f)))))
        }
        HuiFrostedScaffold(topBar = {
            Column {
            HuiTopBar(
                title = "恋雪 · HUI Core", subtitle = "v2.0Plus · BUILT INTO HUI",
                modifier = Modifier.padding(horizontal = 12.dp), onBack = onBack,
                trailing = {
                    IconButton(enabled = !busy, onClick = { action { refresh(true); "核心诊断已更新，请查看设备能力" } }) {
                        Icon(Icons.Default.Refresh, "重新检查核心", tint = colors.accent)
                    }
                }
            )
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().selectableGroup().clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.2f)).padding(4.dp)) {
                listOf("核心概览", "个性外观", "诊断记录").forEachIndexed { index, title ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (tab == index) colors.accent.copy(alpha = 0.18f) else Color.Transparent)
                            .selectable(selected = tab == index, role = Role.Tab, onClick = { tab = index }).padding(vertical = 11.dp), contentAlignment = Alignment.Center
                    ) {
                        ZakoText(title, color = if (tab == index) colors.accent else Color.White.copy(alpha = 0.58f), fontSize = 12.sp,
                            fontWeight = if (tab == index) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent, trackColor = Color.Transparent)
            }
        }) { topInset ->
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, top = topInset + 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (appearance.compactCards) 12.dp else 18.dp)
            ) {
                feedback?.let { message -> item(key = "feedback") {
                    CorePanel(colors) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Default.Info, null, tint = colors.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            SelectionContainer { ZakoText(message, color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp, lineHeight = 19.sp) }
                        }
                    }
                } }
                when (tab) {
                    0 -> {
                        item(key = "hero") {
                            CorePanel(colors) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(54.dp).background(colors.accent.copy(alpha = 0.13f), RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.AutoAwesome, null, tint = colors.accent, modifier = Modifier.size(28.dp))
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        ZakoText("恋雪核心", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(4.dp))
                                        ZakoText("稳定运行，按需工作。", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                                    }
                                    CoreBadge("内置", colors.accent)
                                }
                                Spacer(Modifier.height(18.dp))
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                Spacer(Modifier.height(14.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    CoreMetric("核心版本", "v2.0Plus", colors)
                                    CoreMetric("完整性", when (snapshot?.integrityOk) { true -> "已校验"; false -> "待恢复"; null -> "检查中" }, colors)
                                    CoreMetric("后台模式", "事件触发", colors)
                                }
                                Spacer(Modifier.height(14.dp))
                                ZakoText(snapshot?.detail ?: "正在读取内置核心…", color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp, lineHeight = 19.sp)
                            }
                        }
                        item(key = "capabilities") {
                            CoreSectionTitle("设备能力", "根据真实接口显示可用性")
                            CorePanel(colors) {
                                val features = snapshot?.features.orEmpty()
                                if (features.isEmpty()) ZakoText("尚未检查运行能力，点击刷新按需检测。", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                                features.forEachIndexed { index, feature ->
                                    if (index > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Color.White.copy(alpha = 0.07f))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            ZakoText(feature.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                            Spacer(Modifier.height(4.dp))
                                            ZakoText(feature.detail, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, lineHeight = 17.sp)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        val state = feature.state.name
                                        val installationOnly = feature.id in setOf("zygisk", "lsposed", "hma")
                                        CoreBadge(when (state) {
                                            "AVAILABLE" -> if (installationOnly) "已发现" else "可用"
                                            "UNAVAILABLE" -> if (installationOnly) "未发现" else "不可用"
                                            else -> "待检查"
                                        }, when (state) { "AVAILABLE" -> Color(0xFF9CDEC2); "UNAVAILABLE" -> Color(0xFFD9B688); else -> colors.accent })
                                    }
                                }
                            }
                        }
                        item(key = "power") {
                            CorePanel(colors) {
                                CoreIconTitle(Icons.Default.Eco, "轻量运行", colors)
                                Spacer(Modifier.height(10.dp))
                                ZakoText("无常驻循环、无定时唤醒。只在打开页面、主动检查或执行操作时工作；静态壁纸与默认零模糊让日常界面更轻。", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, lineHeight = 20.sp)
                            }
                        }
                        item(key = "recovery") {
                            CoreSectionTitle("稳定与恢复", "内置资源与可选功能分别管理")
                            CorePanel(colors) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        ZakoText("恢复模式", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(5.dp))
                                        ZakoText("暂停可选功能，保留核心页面和诊断。", color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = snapshot?.recoveryMode == true,
                                        enabled = !busy && snapshot != null,
                                        onCheckedChange = { enabled -> action {
                                            withContext(Dispatchers.IO) { BuiltinCoreManager.setRecoveryMode(context, enabled) }
                                            if (enabled) "已进入恢复模式" else "已退出恢复模式"
                                        } },
                                        colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.base)
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                OutlinedButton(enabled = !busy, onClick = { action { BuiltinCoreManager.repair(context).message } }, modifier = Modifier.fillMaxWidth()) {
                                    Icon(Icons.Default.SettingsBackupRestore, null, Modifier.size(17.dp))
                                    Spacer(Modifier.width(8.dp)); Text("校验并恢复核心资源")
                                }
                                TextButton(enabled = !busy, onClick = { confirmAdb = true }, modifier = Modifier.fillMaxWidth()) { Text("关闭无线 ADB", color = colors.accent) }
                                ZakoText("核心随 APK 一起更新，不进入普通模块卸载流程。恢复模式可以独立排查故障。", color = Color.White.copy(alpha = 0.42f), fontSize = 10.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                    1 -> {
                        item(key = "appearanceHeader") {
                            CoreSectionTitle("你的模块，你的风格", "此页外观独立保存，不影响管理器全局主题")
                            CorePanel(colors) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Wallpaper, null, tint = colors.accent, modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        ZakoText("模块专属壁纸", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                        ZakoText(if (wallpaper != null) "已保存到应用私有目录" else "当前为默认渐变", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                                    }
                                }
                                Spacer(Modifier.height(18.dp))
                                Button(enabled = !busy, onClick = { wallpaperPicker.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.base)) {
                                    Icon(Icons.Default.AddPhotoAlternate, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("选择静态壁纸")
                                }
                                TextButton(enabled = !busy, onClick = { action {
                                    appearance = CoreAppearanceStore.reset(context)
                                    "已恢复核心默认外观"
                                } }, modifier = Modifier.fillMaxWidth()) { Text("恢复默认外观", color = colors.accent) }
                                ZakoText("支持系统可读取的图片，最大 16 MB。自动缩小至适合屏幕的尺寸；文件丢失时回退到默认渐变。", color = Color.White.copy(alpha = 0.45f), fontSize = 10.sp, lineHeight = 17.sp)
                            }
                        }
                        item(key = "palette") {
                            CorePanel(colors) {
                                CoreIconTitle(Icons.Default.Palette, "配色方案", colors)
                                Spacer(Modifier.height(16.dp))
                                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    listOf("moonlight" to "月光紫", "glacier" to "冰川青", "rose" to "雾玫瑰").forEach { (key, title) ->
                                        val choice = coreColors(key)
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                            .background(choice.glow.copy(alpha = 0.85f))
                                            .border(if (appearance.palette == key) 2.dp else 1.dp, if (appearance.palette == key) choice.accent else Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                                            .selectable(selected = appearance.palette == key, enabled = !busy, role = Role.RadioButton,
                                                onClick = { appearance = CoreAppearanceStore.save(context, appearance.copy(palette = key)) })
                                            .padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Box(Modifier.size(20.dp).background(choice.accent, CircleShape))
                                            Spacer(Modifier.height(9.dp))
                                            ZakoText(title, color = choice.accent, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "dim") {
                            CorePanel(colors) {
                                CoreIconTitle(Icons.Default.Contrast, "壁纸遮罩", colors)
                                Spacer(Modifier.height(12.dp))
                                ZakoText("暗化 ${(appearance.dim * 100).toInt()}%", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                                Slider(value = appearance.dim, valueRange = 0.25f..0.85f, enabled = !busy && wallpaper != null,
                                    onValueChange = { appearance = appearance.copy(dim = it); appearanceDirty = true },
                                    onValueChangeFinished = { savePendingAppearance() },
                                    colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent))
                                ZakoText("保留足够对比度，让文字在浅色壁纸上也清晰。", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
                            }
                        }
                        item(key = "blur") {
                            CorePanel(colors) {
                                CoreIconTitle(Icons.Default.BlurOn, "背景柔化", colors)
                                Spacer(Modifier.height(12.dp))
                                ZakoText(if (Build.VERSION.SDK_INT >= 31) "模糊 ${appearance.blurDp.toInt()} dp" else "当前系统使用无模糊背景", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                                Slider(value = appearance.blurDp, valueRange = 0f..24f,
                                    enabled = !busy && wallpaper != null && Build.VERSION.SDK_INT >= 31,
                                    onValueChange = { appearance = appearance.copy(blurDp = it); appearanceDirty = true },
                                    onValueChangeFinished = { savePendingAppearance() },
                                    colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent))
                                ZakoText("默认关闭以减少图形处理。Android 12 及以上可启用，效果仅应用于静态壁纸。", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp, lineHeight = 17.sp)
                            }
                        }
                        item(key = "compact") {
                            CorePanel(colors) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        ZakoText("紧凑卡片", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(4.dp))
                                        ZakoText("缩小卡片间距，保留内容字号。", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                                    }
                                    Switch(checked = appearance.compactCards, enabled = !busy,
                                        onCheckedChange = { appearance = CoreAppearanceStore.save(context, appearance.copy(compactCards = it)) },
                                        colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.base))
                                }
                            }
                        }
                    }
                    else -> {
                        item(key = "diagnostics") {
                            CoreSectionTitle("核心诊断", "只有主动检查时才探测运行接口")
                            CorePanel(colors) {
                                SelectionContainer { ZakoText(diagnostics, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace) }
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = !busy, onClick = { action { refresh(true); "核心诊断已更新，请查看设备能力" } }, modifier = Modifier.weight(1f)) { Text("重新检查") }
                                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(diagnostics)); feedback = "诊断已复制" }, modifier = Modifier.weight(1f)) { Text("复制诊断") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmAdb) AlertDialog(
        onDismissRequest = { confirmAdb = false },
        title = { Text("关闭无线 ADB") },
        text = { Text("将请求系统关闭无线调试，当前无线 ADB 连接可能断开。此操作需要 Root 授权。") },
        confirmButton = { TextButton(onClick = { confirmAdb = false; action { BuiltinCoreManager.disableWirelessAdb(context).message } }) { Text("关闭无线 ADB") } },
        dismissButton = { TextButton(onClick = { confirmAdb = false }) { Text("取消") } }
    )
}

@Composable
private fun CorePanel(colors: CoreColors, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(colors.base.copy(alpha = 0.78f))
            .border(1.dp, colors.accent.copy(alpha = 0.13f), RoundedCornerShape(24.dp)).padding(20.dp),
        verticalArrangement = Arrangement.Top, content = content
    )
}

@Composable
private fun CoreSectionTitle(title: String, subtitle: String) {
    Column(Modifier.padding(start = 2.dp, bottom = 8.dp)) {
        ZakoText(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        ZakoText(subtitle, color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun CoreIconTitle(icon: ImageVector, title: String, colors: CoreColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = colors.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        ZakoText(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CoreMetric(label: String, value: String, colors: CoreColors) {
    Column {
        ZakoText(label, color = Color.White.copy(alpha = 0.45f), fontSize = 10.sp)
        Spacer(Modifier.height(5.dp))
        ZakoText(value, color = colors.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CoreBadge(title: String, tint: Color) {
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 9.dp, vertical = 5.dp)) {
        ZakoText(title, color = tint, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}
