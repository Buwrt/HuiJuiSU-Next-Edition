package com.huijui.sunext.edition.feature.toolbox

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.*
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.rememberIsLifecycleStarted
import com.huijui.sunext.edition.core.ui.component.rememberPausableInfiniteTransition
import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import com.huijui.sunext.edition.core.ui.effect.HuiMotion
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.ui.design.HuiIconBadge
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceInfo(
    val brand: String = "未知", val model: String = "未知",
    val androidVer: String = "未知", val kernelVer: String = "未知",
    val fingerprint: String = "未知", val selinux: String = "Unknown"
)

/**
 * 主页。
 *
 * 相比旧版的改动（每一条都是能看见的问题）：
 *   1. **不再有全屏转圈**。旧版 `isLoading` 一置 true 就把整页换成 CircularProgressIndicator，
 *      点一下刷新按钮整页闪一下白 —— 现在只在卡片角上转一个小圈，内容永远在场。
 *   2. **状态卡是唯一视觉焦点**。旧版有三张同样权重的全宽卡（状态卡 + 刷入卡 + 重载卡），
 *      用户根本不知道该看哪。现在改成「状态卡 + 常用任务入口」。
 *   3. **状态切换有连续过渡**。状态图标、圆点与文案连续切换，
 *      卡片与设置页共用通透玻璃；dot 在工作状态下才呼吸。
 *   4. **状态不再三重探测**。旧版一次刷新里既跑 RootManagerDetector 又跑 isRooted()，
 *      外层还套 5s 超时（经常超时后显示旧状态）。现在统一走 RootStatusRepository。
 *   5. 修掉了状态栏 padding 加两次导致顶部空白过高、以及底部 100dp + 120dp 双重留白。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolboxScreen(
    onNavigateToFlash: () -> Unit,
    onNavigateToOverride: () -> Unit,
    onNavigateToModule: () -> Unit,
    onNavigateToHotInstall: () -> Unit,
    onNavigateToRootCheck: () -> Unit,
    onNavigateToKpInstall: () -> Unit,
    onNavigateToKpm: () -> Unit,
    onNavigateToHiding: () -> Unit,
    onNavigateToSuperuser: () -> Unit,
    onNavigateToAppearanceBackup: () -> Unit,
    onNavigateToDiagnostics: () -> Unit,
    onNavigateToPerformance: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // 系统补丁（APD）状态：读取 /data/adb/apd 与 APK 内置 libapd.so 的摘要比对。
    // 不缓存成"我以为装好了"，每次进首页从内核/磁盘回读。
    var systemPatchStatus by remember {
        mutableStateOf(SystemPatchManager.Status(SystemPatchManager.State.NOT_INSTALLED))
    }
    LaunchedEffect(Unit) {
        systemPatchStatus = withContext(Dispatchers.IO) { SystemPatchManager.status(context) }
    }

    val status by RootStatusRepository.status.collectAsState()
    val isRefreshing by RootStatusRepository.isRefreshing.collectAsState()
    val probeHealth by RootStatusRepository.probeHealth.collectAsState()
    val policyState by SuperUserRepository.policyState.collectAsState()

    var deviceInfo by remember { mutableStateOf(DeviceInfo()) }
    var currentTime by remember { mutableStateOf("") }

    // ── 时钟：只在分钟变化时重组，且切后台立刻停 ────────────────────
    //    之前是无条件 5 秒醒一次 —— 后台也照跑，等于一个常量唤醒源。
    val clockStarted = rememberIsLifecycleStarted()
    LaunchedEffect(clockStarted) {
        if (!clockStarted) return@LaunchedEffect
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        var last = ""
        while (true) {
            val now = sdf.format(Date())
            if (now != last) {
                last = now
                currentTime = now
            }
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    // ── 设备信息：一次 IO，别在每次刷新里重建 ──────────────────────────
    LaunchedEffect(Unit) {
        deviceInfo = withContext(Dispatchers.IO) {
            // DeviceInfoProvider 把 6 个字段合并成 1 条 shell 命令并做 5 秒缓存，
            // 比逐个 getprop/Build.* 更准（部分 ROM 的 Build 字段与 getprop 不一致），
            // 也避免反复刷新时重复跑命令。它本来就是为这块写的，只是没接上。
            val info = try { DeviceInfoProvider.get() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (info != null) {
                DeviceInfo(
                    brand = info.brand,
                    model = info.model,
                    androidVer = info.androidVer,
                    kernelVer = info.kernelVer,
                    fingerprint = info.fingerprint,
                    selinux = info.selinux
                )
            } else {
                DeviceInfo(
                    brand = Build.MANUFACTURER ?: "未知",
                    model = Build.MODEL ?: "未知",
                    androidVer = Build.VERSION.RELEASE ?: "未知",
                    kernelVer = System.getProperty("os.version") ?: "未知",
                    fingerprint = Build.FINGERPRINT ?: "未知"
                )
            }
        }
    }

    // One check when visible; no repeated su requests on a timer.
    val started = rememberIsLifecycleStarted()
    LaunchedEffect(started) { if (started) RootStatusRepository.refresh() }
    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(probeHealth.checkedAtElapsedMs, started) {
        if (!started) return@LaunchedEffect
        nowElapsedMs = SystemClock.elapsedRealtime()
        probeHealth.checkedAtElapsedMs?.let { checkedAt ->
            val remaining = RootMigrationPlan.FRESHNESS_MS + 1 - (nowElapsedMs - checkedAt)
            if (remaining in 1..(RootMigrationPlan.FRESHNESS_MS + 1)) {
                delay(remaining)
                nowElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }
    val readiness = assessHomeReadiness(status, probeHealth, policyState, nowElapsedMs)
    val displayStatus = if (status is HuiRootStatus.Working && !readiness.rootReady) HuiRootStatus.Unknown else status
    val accent = AppSettings.accentColor.color

    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        // Measure the usable width so compact screens and large fonts can use one column.
        val contentWidth = maxWidth.coerceAtMost(960.dp) - HuiSpace.screen * 2
        val columnCount = ((contentWidth + 14.dp) / (144.dp * fontScale + 14.dp))
            .toInt().coerceIn(1, 3)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            modifier = Modifier.widthIn(max = 960.dp).fillMaxSize().padding(horizontal = HuiSpace.screen),
            contentPadding = PaddingValues(top = HuiSpace.contentTop + LocalHuiTopContentPadding.current, bottom = HuiSpace.contentBottom + LocalHuiBottomContentPadding.current),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                HeaderRow(
                    currentTime = currentTime,
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch { RootStatusRepository.refresh(force = true) }
                    }
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                HeroStatusCard(
                    status = displayStatus,
                    grantedCount = readiness.grantedCount,
                    onClick = onNavigateToKpInstall
                )
            }

            item(span = { GridItemSpan(maxLineSpan) }, key = "next-step") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ZakoText(readiness.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        ZakoText(readiness.detail, color = Color.White.copy(alpha = 0.82f), fontSize = 12.sp, lineHeight = 18.sp)
                        TextButton(onClick = {
                            when (readiness.nextStep) {
                                HomeNextStep.CHECK_ROOT -> onNavigateToKpInstall()
                                HomeNextStep.MODULES -> onNavigateToModule()
                                HomeNextStep.DIAGNOSTICS -> onNavigateToDiagnostics()
                                HomeNextStep.KPM -> onNavigateToKpm()
                            }
                        }) { ZakoText(readiness.nextLabel, color = accent) }
                    }
                }
            }
            item { QuickActionCard(Icons.Default.Build, "修补 / 安装", "boot / init_boot · KernelPatch", accent, onNavigateToKpInstall, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.Extension, "KPM 管理", "加载 / 卸载内核补丁模块", Color(0xFF00E5FF), onNavigateToKpm, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.VisibilityOff, "隐藏与清理", "隐藏名单 · 11 类痕迹 · 一键可逆恢复", Color(0xFF7E57C2), onNavigateToHiding, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.VerifiedUser, "兼容诊断", "只读检查权限来源与兼容范围", Color(0xFF90A4AE), onNavigateToRootCheck, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.Security, "应用授权", readiness.policyLabel, Color(0xFF81C784), onNavigateToSuperuser, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.Extension, "模块管理", readiness.moduleLabel, Color(0xFF8B5CF6), onNavigateToModule, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.Backup, "外观备份", "主题参数、语言与配置恢复", Color(0xFF4FC3F7), onNavigateToAppearanceBackup, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.BugReport, "本地诊断", "预览、保存与分享报告", Color(0xFFFFB74D), onNavigateToDiagnostics, horizontal = columnCount == 1) }
            item { QuickActionCard(Icons.Default.Speed, "性能与监控", "CPU 状态与监控通知", Color(0xFFFF80AB), onNavigateToPerformance, horizontal = columnCount == 1) }
            item(span = { GridItemSpan(maxLineSpan) }, key = "system-patch") {
                SystemPatchCard(
                    status = systemPatchStatus,
                    onStatusChanged = { systemPatchStatus = it }
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "advanced-install") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        ZakoText("进阶安装", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onNavigateToKpInstall) { ZakoText("KernelPatch 安装", color = accent) }
                            TextButton(onClick = onNavigateToOverride) { ZakoText("镜像修补", color = accent) }
                            TextButton(onClick = onNavigateToFlash) { ZakoText("分区刷入", color = accent) }
                            TextButton(onClick = onNavigateToHotInstall) { ZakoText("HUI 模式", color = accent) }
                        }
                    }
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                DeviceInfoCard(deviceInfo, systemPatchStatus)
            }
        }
    }

}

// ─────────────────────────────────────────────────────────────────────
// 头部：时钟 + 刷新
// ─────────────────────────────────────────────────────────────────────

@Composable
private fun HeaderRow(
    currentTime: String,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(HuiSpace.m),
        verticalAlignment = Alignment.Bottom
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val fontScale = LocalDensity.current.fontScale
            val clockSize = (maxWidth.value / (3.1f * fontScale)).coerceAtMost(68f).sp
            Column {
                ZakoText(
                    "SYSTEM TIME",
                    color = Color.White.huiTertiary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 3.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = currentTime.ifEmpty { "--:--" },
                    maxLines = 1,
                    softWrap = false,
                    style = TextStyle(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.White, Color(0xFFE2E2E6), Color.White.copy(alpha = 0.65f))
                        ),
                        fontSize = clockSize,
                        fontWeight = FontWeight.Light,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.sp,
                        shadow = Shadow(
                            color = AppSettings.accentColor.color.copy(alpha = 0.45f),
                            offset = Offset(0f, 8f),
                            blurRadius = 22f
                        )
                    )
                )
            }
        }

        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp).semantics { contentDescription = "正在刷新状态" },
                    strokeWidth = 2.dp,
                    color = AppSettings.accentColor.color
                )
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "刷新状态",
                        tint = Color.White.huiSecondary
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────
// Hero 状态卡
// ─────────────────────────────────────────────────────────────────────

@Composable
private fun HeroStatusCard(
    status: HuiRootStatus,
    grantedCount: Int?,
    onClick: () -> Unit
) {
    val probeHealth by RootStatusRepository.probeHealth.collectAsState()
    val isRefreshing by RootStatusRepository.isRefreshing.collectAsState()
    val target = statusColor(status)
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = HuiMotion.duration(650), easing = FastOutSlowInEasing),
        label = "heroStatusColor"
    )
    val title = if (isRefreshing) "检测中..." else statusTitle(status)
    val isWorking = status.isWorking

    val transition = rememberPausableInfiniteTransition("heroPulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "heroPulse"
    )
    val breath = if (isWorking) pulse else 0f

    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 与设置页共用通透玻璃，状态色仅用于图标、圆点与授权标记。
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(color.copy(alpha = 0.14f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Shield, null, tint = color, modifier = Modifier.size(24.dp))
                    }
                    Spacer(modifier = Modifier.width(HuiSpace.m))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(color = color, breath = breath, active = isWorking)
                            Spacer(modifier = Modifier.width(6.dp))
                            ZakoText(
                                "ROOT STATUS",
                                color = Color.White.huiSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 1.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        AnimatedContent(
                            targetState = title,
                            transitionSpec = {
                                ((fadeIn(tween(HuiMotion.duration(260))) + scaleIn(initialScale = 0.94f, animationSpec = tween(HuiMotion.duration(260)))) togetherWith fadeOut(tween(HuiMotion.duration(140))))
                                    .using(if (HuiMotion.disabled()) null else SizeTransform())
                            },
                            label = "heroTitle"
                        ) { text ->
                            ZakoText(text, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                ZakoText(
                    if (status is HuiRootStatus.Unknown && !isRefreshing && probeHealth.isVerified) "上次检查已过期 · 点此重新确认"
                    else if (status is HuiRootStatus.Unknown && !isRefreshing) probeHealth.detail else subtitled(status),
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Row(
                    modifier = Modifier
                        .background(color.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZakoText("授权", color = Color.White.huiSecondary, fontSize = 11.sp)
                    Text(
                        text = grantedCount?.toString() ?: "未核验",
                        color = if (grantedCount == null) Color.White.copy(alpha = 0.85f) else color,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color, breath: Float, active: Boolean) {
    Box(contentAlignment = Alignment.Center) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer {
                        scaleX = 0.72f + breath * 0.46f
                        scaleY = 0.72f + breath * 0.46f
                        alpha = 0.34f - breath * 0.22f
                    }
                    .background(color, CircleShape)
            )
        }
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
    }
}

// ─────────────────────────────────────────────────────────────────────
// 快捷入口
// ─────────────────────────────────────────────────────────────────────

@Composable
private fun QuickActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
    horizontal: Boolean = false
) {
    val labels: @Composable () -> Unit = {
        ZakoText(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp)
    }
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        if (horizontal) {
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                HuiIconBadge(icon = icon, tint = tint, size = 38.dp, iconSize = 20.dp)
                Spacer(Modifier.width(HuiSpace.m))
                Column(modifier = Modifier.weight(1f)) { labels() }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp)) {
                HuiIconBadge(icon = icon, tint = tint, size = 38.dp, iconSize = 20.dp)
                Spacer(modifier = Modifier.height(10.dp))
                labels()
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────
// 设备信息
// ─────────────────────────────────────────────────────────────────────

@Composable
private fun DeviceInfoCard(deviceInfo: DeviceInfo, patchStatus: SystemPatchManager.Status) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrow by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = HuiMotion.duration(260), easing = FastOutSlowInEasing),
        label = "deviceArrow"
    )

    GlassCard(
        modifier = Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "已展开" else "已折叠" },
        onClick = { expanded = !expanded }
    ) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZakoText(
                    "系统与设备信息",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Default.ExpandMore,
                    null,
                    tint = Color.White.huiTertiary,
                    modifier = Modifier.rotate(arrow)
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = tween(HuiMotion.duration(260))) + fadeIn(tween(HuiMotion.duration(220))),
                exit = shrinkVertically(animationSpec = tween(HuiMotion.duration(200))) + fadeOut(tween(HuiMotion.duration(140)))
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    DeviceInfoRow("管理器版本", patchStatus.managerVersion.ifBlank { "未知" })
                    DeviceInfoRow(
                        "内核补丁版本",
                        if (patchStatus.kernelPatchVersion != 0L)
                            "0.13.9 · 版本码 ${patchStatus.kernelPatchVersion}"
                        else "未认证"
                    )
                    DeviceInfoRow(
                        "su 可执行文件",
                        patchStatus.suPath.ifBlank { "/system/bin/su（默认）" }
                    )
                    DeviceInfoRow("设备型号", "${deviceInfo.brand} ${deviceInfo.model}")
                    DeviceInfoRow("系统版本", "Android ${deviceInfo.androidVer}")
                    // osMajorVersion / isHyperOs 这两个字段之前只写不读，设备信息里正好展示出来
                    if (AppSettings.osMajorVersion.isNotBlank() && AppSettings.osMajorVersion != "Android") {
                        DeviceInfoRow(
                            "ROM",
                            AppSettings.osMajorVersion + if (AppSettings.isXiaomiDevice) " (小米系)" else ""
                        )
                    }
                    DeviceInfoRow("内核版本", deviceInfo.kernelVer)
                    DeviceInfoRow("SELinux", deviceInfo.selinux)
                    DeviceInfoRow("系统指纹", deviceInfo.fingerprint)
                }
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val compact = maxWidth < 360.dp * LocalDensity.current.fontScale
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ZakoText(label, color = Color.White.huiTertiary, fontSize = 11.sp)
                ZakoText(value, color = Color.White, fontSize = 12.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ZakoText(label, color = Color.White.huiTertiary, fontSize = 12.sp)
                ZakoText(
                    value,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────
// 状态映射
// ─────────────────────────────────────────────────────────────────────

private fun statusColor(status: HuiRootStatus): Color = when (status) {
    HuiRootStatus.Unknown -> Color(0xFF8E8E96)
    HuiRootStatus.NotRooted -> Color(0xFFEF4444)
    is HuiRootStatus.Locked -> Color(0xFFFFC107)
    is HuiRootStatus.Working -> when (status.engine) {
        HuiEngine.KERNEL_PATCH -> Color(0xFF81C784)             // 完整管理器：绿
        HuiEngine.KERNEL_PATCH_COMPANION -> Color(0xFF00E5FF)   // 辅助器：青，明确区别于管理器
        HuiEngine.HUI_NATIVE -> Color(0xFF81C784)   // 纯血：绿
        HuiEngine.HUI_ALONGSIDE -> Color(0xFF00E5FF) // 叠加：青
        HuiEngine.HUI_STALE -> Color(0xFFFFC107)     // 残留：琥珀
        HuiEngine.BORROWED -> Color(0xFF4FC3F7)      // 借用：蓝
    }
}

private fun statusTitle(status: HuiRootStatus): String = when (status) {
    HuiRootStatus.Unknown -> "状态待确认"
    HuiRootStatus.NotRooted -> "未取得 Root"
    is HuiRootStatus.Locked -> "已锁定"
    is HuiRootStatus.Working -> when (status.engine) {
        HuiEngine.KERNEL_PATCH -> "工作中 · Root 管理器"
        HuiEngine.KERNEL_PATCH_COMPANION -> "工作中 (KernelPatch)"
        HuiEngine.HUI_NATIVE -> "工作中 (HUI)"
        HuiEngine.HUI_ALONGSIDE -> "工作中 (HUI · ${managerLabel(status.manager)})"
        HuiEngine.HUI_STALE -> "引擎未响应"
        // 用户的表述更直观：把管理器名字放在前面，"Magisk 兼容模式"
        HuiEngine.BORROWED -> "${managerLabel(status.manager)} 兼容模式"
    }
}

/** detector 认不出来时不要显示 "None" / "Unknown"，给一个人话标签。 */
private fun managerLabel(manager: RootManager): String = when (manager) {
    RootManager.NONE, RootManager.UNKNOWN -> "通用 su"
    else -> manager.shortName
}

private fun subtitled(status: HuiRootStatus): String = when (status) {
    HuiRootStatus.Unknown -> "正在探测底层引擎"
    HuiRootStatus.NotRooted -> "点此修补 boot / init_boot，刷回后即可取得内核级 Root"
    is HuiRootStatus.Locked -> "作弊哨兵已触发 · ${EnvironmentPurge.remainingLockText()}"
    is HuiRootStatus.Working -> when (status.engine) {
        // 管理器形态：展示版本 / SuperCall / KPM 详情
        HuiEngine.KERNEL_PATCH -> status.detail
        // 外部内核：能力全部开放，但身份是辅助器，必须如实标注
        HuiEngine.KERNEL_PATCH_COMPANION ->
            "${status.detail}\n当前 Root 由外部内核提供（辅助器形态）；要成为独立的内核级 Root 管理器：" +
                "进「安装」页用本应用重新修补并安装（自动备份 + 原地刷写 + 写后校验 + 重启验收）"
        HuiEngine.HUI_STALE ->
            "${status.detail} · KernelPatch 未激活或 SuperKey 不匹配；" +
                "请在「修补 / 安装」填入刷入时用的同一 SuperKey 后点右上角刷新，" +
                "或导出镜像用 fastboot 刷入并重启"
        else -> status.detail
    }
}
