package com.huijui.sunext.edition.feature.toolbox

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.HuiJuiManager
import com.huijui.sunext.edition.core.root.DirectInstaller
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Image export and patching are explicit actions, separate from loading the LKM. */
@Composable
fun CoreOverrideScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var logs by remember { mutableStateOf(listOf("请选择镜像修补方式。")) }
    var isRunning by remember { mutableStateOf(false) }
    var patchJob by remember { mutableStateOf<Job?>(null) }
    var outputPath by remember { mutableStateOf<String?>(null) }
    var kernel by remember { mutableStateOf("正在读取内核信息…") }
    fun log(message: String) { scope.launch(Dispatchers.Main.immediate) { logs = (logs + message).takeLast(400) } }

    LaunchedEffect(Unit) {
        kernel = withContext(Dispatchers.IO) {
            val info = HuiJuiManager.readKernelInfo()
            "内核 " + info.kernelVersion + " · KMI " + (info.androidKmi ?: "未识别")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && !isRunning) {
            isRunning = true
            outputPath = null
            logs = listOf("正在准备本地镜像修补…")
            patchJob = scope.launch {
                try {
                    val output = DirectInstaller.patchImage(context, uri, ::log)
                    outputPath = DirectInstaller.lastOutputUri?.toString() ?: output?.absolutePath
                    if (output == null) log("镜像修补未完成，请检查下方诊断。")
                } catch (cancelled: CancellationException) {
                    log("操作已取消，请核对输出与日志。")
                    throw cancelled
                } catch (failure: Exception) { log("修补失败：" + failure.message)
                } finally { isRunning = false }
            }
        }
    }

    HuiFrostedScaffold(
        topBar = {
            Column {
                HuiTopBar("镜像修补", modifier = Modifier.padding(horizontal = 8.dp), subtitle = "BOOT IMAGE PATCH", onBack = onBack)
                if (isRunning) LinearProgressIndicator(Modifier.fillMaxWidth(), color = AppSettings.accentColor.color)
            }
        }
    ) { topInset ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = topInset + 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ZakoText(kernel, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            ZakoText("使用与当前固件一致的原厂 boot.img 或 init_boot.img。本地文件修补无需 Root；读取当前槽位需要已验证的 Root。此页面仅导出候选镜像，请核对内核与日志，启动结果尚未验证。", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 20.sp)
            Button(onClick = { picker.launch("*/*") }, enabled = !isRunning, modifier = Modifier.fillMaxWidth()) { Text("选择本地镜像修补") }
            OutlinedButton(
                enabled = !isRunning, modifier = Modifier.fillMaxWidth(),
                onClick = {
                    isRunning = true
                    outputPath = null
                    logs = listOf("正在准备只读提取当前槽位…")
                    patchJob = scope.launch {
                        try {
                            val ok = DirectInstaller.installActiveSlot(context, ::log)
                            if (ok) outputPath = DirectInstaller.lastOutputUri?.toString() ?: DirectInstaller.lastOutputFile?.absolutePath
                        } catch (cancelled: CancellationException) {
                            log("操作已取消，请核对输出与日志。")
                            throw cancelled
                        } catch (failure: Exception) { log("提取失败：" + failure.message)
                        } finally { isRunning = false }
                    }
                }
            ) { Text("提取当前槽位并导出修补镜像") }
            if (isRunning) {
                TextButton(onClick = { patchJob?.cancel() }, modifier = Modifier.fillMaxWidth()) {
                    Text("取消当前操作")
                }
            }
            outputPath?.let { path ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZakoText("修补候选镜像（启动未验证）", color = Color(0xFF81C784))
                        SelectionContainer { ZakoText(path, color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
                        TextButton(onClick = { clipboard.setText(AnnotatedString(path)) }) { Text("复制输出位置") }
                    }
                }
            }
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        ZakoText("操作日志", color = Color.White)
                        TextButton(onClick = { clipboard.setText(AnnotatedString(logs.joinToString("\n"))) }) { Text("复制日志") }
                    }
                    SelectionContainer {
                        ZakoText(logs.joinToString("\n"), color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
                    }
                }
            }
        }
    }
}
