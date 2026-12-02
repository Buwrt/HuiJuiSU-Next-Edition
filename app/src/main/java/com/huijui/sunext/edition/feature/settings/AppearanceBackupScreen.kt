package com.huijui.sunext.edition.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AppearanceBackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var selecting by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<AppearanceBackup?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val busy = selecting || working
    val accent = AppSettings.accentColor.color

    fun action(block: suspend () -> Unit) {
        if (working || selecting) return
        working = true
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { feedback = "操作未完成：${failure.message ?: "请重试"}" }
            finally { working = false }
        }
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        selecting = false
        if (uri != null) action {
            val value = AppearanceBackupStore.capture(context)
            AppearanceBackupStore.write(context, uri, value)
            feedback = "已导出 12 项外观与语言设置。图片、视频及其路径均未写入备份。"
        }
    }
    val importBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selecting = false
        if (uri != null) action {
            pending = null
            val value = AppearanceBackupStore.read(context, uri)
            pending = value
            feedback = "备份校验通过。请先查看下方预览，再确认是否应用；当前设置尚未改变。"
        }
    }
    fun choose(block: () -> Unit) {
        if (selecting || working) return
        selecting = true
        try { block() }
        catch (cancelled: CancellationException) { selecting = false; throw cancelled }
        catch (failure: Exception) {
            selecting = false
            feedback = "无法打开系统文件选择器：${failure.message ?: "请重试"}"
        }
    }

    HuiFrostedScaffold(
        topBar = {
            Column {
                HuiTopBar(title = "外观备份", subtitle = "OFFLINE APPEARANCE BACKUP", onBack = onBack,
                    modifier = Modifier.padding(horizontal = HuiSpace.s))
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accent)
            }
        }
    ) { topInset ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = HuiSpace.screen),
            contentPadding = PaddingValues(top = topInset + HuiSpace.s, bottom = HuiSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(HuiSpace.m)
        ) {
            item(key = "scope") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ZakoText("只带走你的外观偏好", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        ZakoText("备份 12 项：全局主色、材质、动画样式与速度、圆角、遮罩、缩放、语言，以及核心页面遮罩、模糊、配色和紧凑卡片。",
                            color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 19.sp)
                        ZakoText("图片与视频本体、文件路径和当前选择类型均不包含。恢复时保留当前壁纸文件与所选类型，只恢复备份中的显示参数。",
                            color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, lineHeight = 19.sp)
                        ZakoText("UTF-8 properties 文本 · schema 1 · 最大 64 KiB · 无需联网",
                            color = Color.White.copy(alpha = 0.45f), fontSize = 10.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(enabled = !busy, onClick = { choose { exportBackup.launch("${AppIdentity.NAME_EN}-appearance.properties") } }, modifier = Modifier.weight(1f)) {
                                Text("导出外观")
                            }
                            OutlinedButton(enabled = !busy, onClick = { choose { importBackup.launch(arrayOf("text/*", "application/octet-stream")) } }, modifier = Modifier.weight(1f)) {
                                Text("选择备份")
                            }
                        }
                        if (selecting) ZakoText("等待系统文件选择…", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                    }
                }
            }
            feedback?.let { message -> item(key = "feedback") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(message, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, lineHeight = 19.sp) }
                        TextButton(onClick = { clipboard.setText(AnnotatedString(message)) }) { Text("复制提示") }
                    }
                }
            } }
            pending?.let { value -> item(key = "preview") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ZakoText("待导入设置", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        ZakoText("预览不会修改任何设置。确认后，主题与语言将立即更新。", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                        appearancePreview(value).forEach { (label, setting) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                                ZakoText(label, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(setting, color = accent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        Button(enabled = !busy, onClick = { confirmApply = true }, modifier = Modifier.fillMaxWidth()) { Text("应用这份外观") }
                        TextButton(enabled = !busy, onClick = { pending = null; feedback = "已取消待导入设置，当前设置未改变。" }, modifier = Modifier.fillMaxWidth()) { Text("取消导入") }
                    }
                }
            } }
        }
    }
    if (confirmApply && pending != null) AlertDialog(
        onDismissRequest = { confirmApply = false },
        title = { Text("应用备份中的外观？") },
        text = { Text("将恢复预览中的 12 项外观与语言设置。当前壁纸文件和所选类型保持不变，显示参数按备份恢复。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            val value = pending
            confirmApply = false
            if (value != null) action {
                AppearanceBackupStore.apply(context, value)
                pending = null
                feedback = "已应用外观与语言设置，并提交保存。当前壁纸文件和所选类型已保留。"
            }
        }) { Text("确认应用") } },
        dismissButton = { TextButton(onClick = { confirmApply = false }) { Text("取消") } }
    )
}

private fun appearancePreview(value: AppearanceBackup): List<Pair<String, String>> = listOf(
    "全局主色" to when (value.accent) { "GREEN" -> "极客绿"; "CYBER_BLUE" -> "赛博蓝"; "FLAME_RED" -> "烈焰红"; else -> "纯白" },
    "卡片材质" to when (value.material) { "LIQUID_GLASS" -> "液态玻璃"; "SOFT_GLASS" -> "柔光玻璃"; "GLASS" -> "毛玻璃"; "SOLID" -> "实心"; else -> "无材质" },
    "动画样式" to when (value.animation) { "SPRING" -> "弹簧"; "SMOOTH" -> "平滑"; else -> "关闭" },
    "动画速度" to "${value.animationScale}×", "卡片圆角" to "${value.cornerRadius} dp",
    "全局遮罩" to "${(value.wallpaperDim * 100).toInt()}%",
    "壁纸缩放" to when (value.wallpaperScale) { "FIT" -> "完整显示"; "FILL" -> "拉伸"; else -> "裁切铺满" },
    "语言" to value.language, "核心遮罩" to "${(value.coreDim * 100).toInt()}%",
    "核心模糊" to "${value.coreBlur} dp",
    "核心配色" to when (value.corePalette) { "glacier" -> "冰川青"; "rose" -> "雾玫瑰"; else -> "月光紫" },
    "紧凑卡片" to if (value.coreCompact) "开启" else "关闭"
)
