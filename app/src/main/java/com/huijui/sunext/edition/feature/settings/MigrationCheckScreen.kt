package com.huijui.sunext.edition.feature.settings

import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.core.root.*
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Explicit, read-only preflight; entering this page does not start another su request. */
@Composable
fun MigrationCheckScreen(
    onBack: () -> Unit,
    onOpenKpInstall: () -> Unit,
    onAppearanceBackup: () -> Unit,
    onModules: () -> Unit,
    onSuperuser: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by RootStatusRepository.status.collectAsState()
    val health by RootStatusRepository.probeHealth.collectAsState()
    val refreshing by RootStatusRepository.isRefreshing.collectAsState()
    var checking by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    val busy = checking || refreshing
    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) nowElapsedMs = SystemClock.elapsedRealtime()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // One expiry wake-up per observation, rather than another periodic Root probe.
    LaunchedEffect(health.checkedAtElapsedMs) {
        nowElapsedMs = SystemClock.elapsedRealtime()
        health.checkedAtElapsedMs?.let { checkedAt ->
            val remaining = RootMigrationPlan.FRESHNESS_MS + 1 - (nowElapsedMs - checkedAt)
            if (remaining in 1..(RootMigrationPlan.FRESHNESS_MS + 1)) {
                delay(remaining)
                nowElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }
    val plan = RootMigrationPlan.assess(status, health, nowElapsedMs)
    val detail = if (health.isVerified && !plan.rootCommandsReady) {
        "上次成功检查的结果已过期，请重新检查当前 Root。"
    } else health.detail.ifBlank { "尚未检查，请点击下方按钮。" }

    HuiFrostedScaffold(
        modifier = Modifier.padding(horizontal = 20.dp),
        topBar = {
            Column {
                HuiTopBar(title = "迁移与兼容", subtitle = AppIdentity.NAME, onBack = onBack)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) { topInset ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset + 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "connection") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZakoText(when {
                            busy -> "正在检查…"
                            plan.rootCommandsReady -> "最近检查：Root 命令执行成功"
                            status is HuiRootStatus.NotRooted -> "未取得 Root 权限"
                            status is HuiRootStatus.Locked -> "授权环境已锁定"
                            else -> "Root 状态待确认"
                        },
                            color = Color.White, fontSize = 18.sp)
                        ZakoText("当前提供者：${plan.providerName}", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                        ZakoText(detail, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                        ZakoText("本页只做只读的兼容检查，不会安装或修补 Root。要取得内核级 Root，请点下方主按钮进入 KernelPatch 修补/安装。",
                            color = Color(0xFFFFD180), fontSize = 12.sp)
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onOpenKpInstall
                        ) { ZakoText("去 KernelPatch 修补 / 安装", fontSize = 14.sp) }
                        ZakoText("点击检查可能唤起原管理器的授权弹窗。检查仅读取状态；超时后请先完成授权，再重新检查。",
                            color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                            checking = true
                            feedback = null
                            scope.launch {
                                try {
                                    RootStatusRepository.invalidate()
                                    RootStatusRepository.refresh(force = true)
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) { feedback = "检查失败：${failure.message ?: "请重试"}" }
                                finally { checking = false }
                            }
                        }) { ZakoText("检查现有 Root") }
                    }
                }
            }
            item(key = "capabilities") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZakoText("授权与兼容范围", color = Color.White, fontSize = 16.sp)
                        ZakoText(plan.policyDetail, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                        ZakoText("KernelPatch 主通道：SuperCall 认证通过后直接读写内核 su allow list，每次修改都回读校验；外部内核为辅助器形态，名单与该内核同域。Magisk：已接入 magisk --sqlite 策略接口并验证结果。KernelSU：仅兼容探测，应用授权仍由原管理器处理。未知或混合后端不会自动选取授权写入目标。",
                            color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                        ZakoText("Root 命令可用不代表已完成独立化：只有刷入本应用修补的 boot、重启并通过专属密钥验收后，才算完整的内核级 Root 管理器。",
                            color = Color(0xFFFFD180), fontSize = 12.sp)
                    }
                }
            }
            item(key = "steps") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ZakoText("切换前逐项确认", color = Color.White, fontSize = 16.sp)
                        ZakoText("先备份与当前系统匹配的原始启动镜像，并保留原管理器安装包。后端切换需按目标方案的设备文档执行；安装 Hypriv 界面本身不会替换底层 Root。", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                        ZakoText("在原管理器允许 Hypriv 使用 Root，再检查本页。其他应用的授权需重新确认，不能直接复制授权数据库或 granted_apps 缓存。", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                        ZakoText("用外观备份迁移主题和语言；逐个核对模块是否支持目标后端。KernelSU 与 Magisk 的模块系统存在冲突，不能据此检查认定可同时启用。旧 .huiark 包的直接覆盖恢复已停用。", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                    }
                }
            }
            item(key = "actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAppearanceBackup, enabled = !busy, modifier = Modifier.fillMaxWidth()) { ZakoText("外观备份与恢复") }
                    OutlinedButton(onClick = onModules, enabled = !busy && plan.rootCommandsReady, modifier = Modifier.fillMaxWidth()) { ZakoText("检查当前模块") }
                    OutlinedButton(onClick = onSuperuser, enabled = !busy && plan.rootCommandsReady, modifier = Modifier.fillMaxWidth()) { ZakoText("查看应用授权") }
                    OutlinedButton(enabled = !busy && health.outcome != RootProbeOutcome.NEVER_CHECKED,
                        modifier = Modifier.fillMaxWidth(), onClick = {
                            try {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "${AppIdentity.NAME} 迁移检查")
                                    putExtra(Intent.EXTRA_TEXT, plan.report(detail))
                                }
                                context.startActivity(Intent.createChooser(send, "分享检查结果"))
                            } catch (failure: Exception) { feedback = "无法分享：${failure.message ?: "请重试"}" }
                        }) { ZakoText("分享检查结果") }
                }
            }
            feedback?.let { message -> item(key = "feedback") { SelectionContainer { ZakoText(message, color = Color.White, fontSize = 12.sp) } } }
        }
    }
}
