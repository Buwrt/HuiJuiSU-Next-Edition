package com.huijui.sunext.edition.feature.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.CrashHandler
import com.huijui.sunext.edition.core.utils.DiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** User-reviewed local diagnostics; opening this page never requests Root. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit, startWithLogs: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(if (startWithLogs) 1 else 0) }
    var report by remember { mutableStateOf<String?>(null) }
    var logs by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    val currentText = if (tab == 0) report else logs

    suspend fun refresh() {
        busy = true
        try {
            if (tab == 0) report = DiagnosticReporter.buildLocal(context)
            else logs = withContext(Dispatchers.IO) { CrashHandler.readRecent(context) }.ifBlank { "暂无崩溃记录。" }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            feedback = "读取失败：${failure.message ?: "请重试"}"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(tab) { refresh() }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val content = pendingExport
        pendingExport = null
        if (uri != null && content != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error("无法打开保存位置")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
                }
                feedback = "已保存诊断文本"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                feedback = "保存失败：${failure.message ?: "请重试"}"
            } finally { busy = false }
        }
    }

    HuiFrostedScaffold(
        modifier = Modifier.padding(horizontal = 20.dp),
        topBar = {
            Column {
                HuiTopBar(title = "本地诊断", subtitle = AppIdentity.NAME, onBack = onBack,
                    trailing = { IconButton(enabled = !busy && pendingExport == null, onClick = { scope.launch { refresh() } }) {
                        Icon(Icons.Default.Refresh, "刷新诊断", tint = Color.White)
                    } })
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                    listOf("应用报告", "崩溃记录").forEachIndexed { index, label ->
                        Tab(selected = tab == index, enabled = !busy && pendingExport == null,
                            onClick = { tab = index }, text = { ZakoText(label) })
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) { topInset ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset + 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "privacy") { GlassCard(Modifier.fillMaxWidth()) {
                ZakoText("本页读取应用版本、系统公开信息、最近 Root 观察缓存和本地崩溃日志，不执行新的 Root 命令或上传数据。常见令牌、邮箱和用户文件路径会自动遮盖；分享前请检查预览。", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
            } }
            feedback?.let { message -> item(key = "feedback") { SelectionContainer { ZakoText(message, color = Color.White, fontSize = 12.sp) } } }
            item(key = "actions") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(enabled = !busy && pendingExport == null && !currentText.isNullOrBlank(), modifier = Modifier.weight(1f), onClick = {
                        pendingExport = currentText
                        try { documentPicker.launch(if (tab == 0) "${AppIdentity.NAME_EN}-diagnostics.txt" else "${AppIdentity.NAME_EN}-crash-log.txt") }
                        catch (failure: Exception) { pendingExport = null; feedback = "无法打开文件选择器：${failure.message}" }
                    }) { ZakoText("保存为文件") }
                    OutlinedButton(enabled = !busy && !currentText.isNullOrBlank(), modifier = Modifier.weight(1f), onClick = {
                        try {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "${AppIdentity.NAME} 本地诊断")
                                putExtra(Intent.EXTRA_TEXT, currentText)
                            }
                            context.startActivity(Intent.createChooser(send, "选择分享应用"))
                        } catch (failure: Exception) { feedback = "无法打开分享面板：${failure.message}" }
                    }) { ZakoText("分享预览内容") }
                }
            }
            item(key = "content-$tab") { GlassCard(Modifier.fillMaxWidth()) {
                SelectionContainer { ZakoText(currentText ?: "正在读取…", color = Color.White.copy(alpha = 0.8f), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 18.sp) }
            } }
            if (tab == 1) item(key = "clear") {
                TextButton(enabled = !busy && pendingExport == null, onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                    ZakoText("清除本地崩溃记录", color = Color(0xFFEF9999))
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { if (!busy) confirmClear = false },
        title = { Text("清除本地崩溃记录？") },
        text = { Text("只删除此应用的本地崩溃日志。已保存或分享的副本不会被删除。") },
        confirmButton = { TextButton(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                try {
                    val cleared = withContext(Dispatchers.IO) { CrashHandler.clearLocalLog(context) }
                    if (cleared) { logs = "暂无崩溃记录。"; report = null; feedback = "本地记录已清除" }
                    else feedback = "清除失败，请重试"
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { feedback = "清除失败：${failure.message}" }
                finally { busy = false; confirmClear = false }
            }
        }) { Text("清除") } },
        dismissButton = { TextButton(enabled = !busy, onClick = { confirmClear = false }) { Text("取消") } }
    )
}
