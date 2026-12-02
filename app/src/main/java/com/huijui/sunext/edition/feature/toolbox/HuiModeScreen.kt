package com.huijui.sunext.edition.feature.toolbox

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import com.huijui.sunext.edition.core.HuiJuiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.*
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.launch

/** Loading a module is a distinct action from opening the kernel console. */
@Composable
fun HuiModeScreen(onBack: () -> Unit, onOpenKernelModules: () -> Unit, onOpenConsole: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var probeKey by remember { mutableIntStateOf(0) }
    var moduleLoaded by remember { mutableStateOf<Boolean?>(null) }
    var matrix by remember { mutableStateOf<KoMatrix.Snapshot?>(null) }
    var imported by remember { mutableStateOf<ImportedKoStore.Imported?>(null) }
    var importResult by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(true) }
    var probeError by remember { mutableStateOf<String?>(null) }
    val status by RootStatusRepository.status.collectAsState()
    val refreshing by RootStatusRepository.isRefreshing.collectAsState()
    val rootHealth by RootStatusRepository.probeHealth.collectAsState()
    val scope = rememberCoroutineScope()
    val working = (status as? HuiRootStatus.Working)?.takeIf { rootHealth.isVerified }
    LaunchedEffect(probeKey) {
        probing = true
        probeError = null
        moduleLoaded = null
        matrix = null
        imported = null
        try {
            val result = withContext(Dispatchers.IO) {
                Triple(HuiJuiManager.isHuiJuiRunning(), KoMatrix.snapshot(context), ImportedKoStore.current(context))
            }
            moduleLoaded = result.first
            matrix = result.second
            imported = result.third
            RootStatusRepository.refresh(force = true)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { probeError = failure.message ?: "诊断读取失败"
        } finally { probing = false }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) {
            importing = true
            scope.launch {
                try {
                    val result = ImportedKoStore.importModule(context, uri)
                    importResult = result.message
                    if (result.ok) probeKey++
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (failure: Exception) { importResult = "导入失败：" + failure.message
                } finally { importing = false }
            }
        }
    }
    val diagnostic = buildString {
        appendLine("HUI module loaded: " + (if (probing) "checking" else moduleLoaded?.toString() ?: "unconfirmed"))
        appendLine("Kernel: " + (matrix?.kernelRelease ?: System.getProperty("os.version")))
        appendLine("KMI: " + (matrix?.currentBranch ?: "unrecognized"))
        appendLine("Compatible asset: " + (matrix?.matchedEntry?.assetName ?: "none"))
        appendLine("Vermagic: " + (matrix?.matchedEntry?.vermagic ?: "none"))
        appendLine("Root: " + (working?.detail ?: rootHealth.detail))
        appendLine("Loader: " + HuiJuiManager.lastError)
        imported?.let { local ->
            appendLine("Imported module: " + local.file.name)
            appendLine("Imported vermagic: " + local.metadata.vermagic)
            appendLine("Imported SHA-256: " + local.sha256)
        }
        probeError?.let { appendLine("Diagnostic error: " + it) }
    }

    HuiFrostedScaffold(
        topBar = {
            HuiTopBar("HUI 模式", modifier = Modifier.padding(horizontal = 8.dp), subtitle = "LOADABLE KERNEL MODULE", onBack = onBack)
        }
    ) { topInset ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, top = topInset + 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZakoText(if (moduleLoaded == true) "HUI 模块已加载" else "HUI 内核接入", color = AppSettings.accentColor.color, fontSize = 20.sp, fontWeight = FontWeight.Medium)
                    ZakoText(
                        when {
                            probing || refreshing -> "正在检查 Root 与内核状态…"
                            status is HuiRootStatus.Locked -> "环境处于锁定状态，请先处理授权限制。"
                            working != null -> working.detail
                            status == HuiRootStatus.NotRooted -> "尚未检测到可用的 Root。加载 LKM 需要已有 Root 权限或启动镜像集成。"
                            else -> rootHealth.detail
                        },
                        color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, lineHeight = 20.sp
                    )
                    probeError?.let { message ->
                        ZakoText(message, color = Color(0xFFFFC107), fontSize = 12.sp)
                    }
                    ZakoText(System.getProperty("os.version").orEmpty(), color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    TextButton(enabled = !refreshing && !probing, onClick = { RootStatusRepository.invalidate(); probeKey++ }) {
                        Text(if (refreshing || probing) "正在检查…" else "重新检查状态", color = AppSettings.accentColor.color)
                    }
                }
            }
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ZakoText("设备专用 HUI 模块", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    ZakoText("非 GKI 或厂商定制内核可导入按该设备源码编译的 HUI .ko。导入时检查架构、协议与精确内核版本；通过后再手动加载。", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp, lineHeight = 18.sp)
                    OutlinedButton(enabled = !importing, onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (importing) "正在校验模块…" else "导入设备专用 .ko")
                    }
                    importResult?.let { ZakoText(it, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp) }
                    imported?.let { local ->
                        ZakoText("已导入：" + local.metadata.vermagic, color = AppSettings.accentColor.color, fontSize = 11.sp)
                        TextButton(enabled = !importing, onClick = {
                            importing = true
                            scope.launch {
                                try {
                                    val cleared = ImportedKoStore.clear(context)
                                    importResult = if (cleared) "已恢复内置模块选择。已加载的内核模块不会因此卸载。" else "清除失败，请重试"
                                    probeKey++
                                } catch (cancelled: CancellationException) { throw cancelled
                                } catch (failure: Exception) { importResult = "清除失败：" + failure.message
                                } finally { importing = false }
                            }
                        }) { Text("使用内置模块") }
                    }
                }
            }
            HuijuiHotInstallCard(onFinished = { probeKey++ })
            GlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZakoText("内核诊断", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    ZakoText(diagnostic, color = Color.White.copy(alpha = 0.55f), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    TextButton(enabled = !probing && !refreshing, onClick = { clipboard.setText(AnnotatedString(diagnostic)) }) { Text("复制诊断") }
                }
            }
            OutlinedButton(onClick = onOpenKernelModules, modifier = Modifier.fillMaxWidth()) { Text("查看模块与内核匹配情况") }
            OutlinedButton(onClick = onOpenConsole, modifier = Modifier.fillMaxWidth()) { Text("打开 HUI 内核控制台") }
            ZakoText(
                "LKM 必须匹配设备内核的 KMI、架构与签名要求；Android 版本本身不能保证兼容。加载失败时请查看内核诊断，不要重复刷入不匹配的模块。",
                color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp, lineHeight = 19.sp
            )
        }
    }
}
