package com.huijui.sunext.edition.feature.toolbox

import android.os.Build
import android.widget.Toast
import com.huijui.sunext.edition.core.ui.language.zakoString
import androidx.compose.animation.core.animateFloatAsState
import com.huijui.sunext.edition.core.ui.effect.huiSpring as spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.huijui.sunext.edition.core.root.CpuInfoProvider
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import com.huijui.sunext.edition.core.utils.SystemMonitorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun CpuControlScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var status by remember { mutableStateOf<CpuInfoProvider.CpuStatus?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isChanging by remember { mutableStateOf(false) }
    val monitoringEnabled = AppSettings.systemMonitorEnabled

    var loadInProgress by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    suspend fun refresh(showLoading: Boolean = false) {
        if (loadInProgress) return
        loadInProgress = true
        if (showLoading || status == null) isLoading = true
        try {
            val observed = withTimeoutOrNull(5_000L) {
                withContext(Dispatchers.IO) { CpuInfoProvider.getStatus() }
            }
            if (observed != null) {
                status = observed
                loadError = null
            } else loadError = "CPU 状态读取超时，可稍后刷新重试"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            loadError = "CPU 状态读取失败：${failure.message ?: "请重试"}"
        } finally {
            isLoading = false
            loadInProgress = false
        }
    }

    fun changeCpu(successMessage: String, operation: suspend () -> Boolean) {
        if (isChanging) return
        isChanging = true
        scope.launch {
            try {
                val completed = withTimeoutOrNull(5_000L) {
                    withContext(Dispatchers.IO) { operation() }
                } ?: false
                refresh()
                Toast.makeText(context, if (completed) successMessage else
                    "切换未完成，请确认 Root 权限并刷新核对当前状态", Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Toast.makeText(context, "切换未完成：${failure.message ?: "请刷新核对当前状态"}", Toast.LENGTH_LONG).show()
            } finally {
                isChanging = false
            }
        }
    }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                refresh()
                delay(3_000)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onBack() }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = Color.White)
                ZakoText("返回", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText("CPU 调度", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Light)
                    ZakoText("实时频率 · 性能模式 · 调度器", color = Color.White.copy(0.6f), fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(0.1f))
                        .clickable(enabled = !loadInProgress) { scope.launch { refresh(showLoading = true) } },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Refresh, "刷新", tint = Color.White.copy(0.8f), modifier = Modifier.size(20.dp)) }
            }
            Spacer(modifier = Modifier.height(16.dp))

            loadError?.let { message ->
                ZakoText(message, color = Color(0xFFEF9A9A), fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp))
            }
            if (isLoading || status == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (isLoading) {
                            CircularProgressIndicator(color = AppSettings.accentColor.color)
                            Spacer(modifier = Modifier.height(16.dp))
                            ZakoText("读取 CPU 状态…", color = Color.White.copy(0.6f), fontSize = 13.sp)
                        } else ZakoText("暂无 CPU 状态，请点击右上角刷新", color = Color.White.copy(0.6f), fontSize = 13.sp)
                    }
                }
            } else {
                val s = status!!
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(top = 20.dp, bottom = 40.dp)) {
                    item { CpuStatusCard(status = s) }
                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF64B5F6).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.NotificationsActive, null, tint = Color(0xFF64B5F6), modifier = Modifier.size(22.dp))
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    ZakoText("系统监控通知", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    ZakoText(if (monitoringEnabled) "已开启：CPU/温度监控，灭屏或低电量暂停" else "已关闭：不显示常驻通知", color = if (monitoringEnabled) Color(0xFF64B5F6) else Color.White.copy(0.5f), fontSize = 12.sp)
                                }
                                Switch(
                                    checked = monitoringEnabled,
                                    onCheckedChange = { want ->
                                        AppSettings.systemMonitorEnabled = want
                                        AppSettings.save()
                                        if (want) {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                val hasPermission = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                                if (!hasPermission) Toast.makeText(context, zakoString("请到系统设置中授予通知权限"), Toast.LENGTH_LONG).show()
                                            }
                                            val started = SystemMonitorService.start(context)
                                            Toast.makeText(context, if (started) zakoString("正在开启监控通知")
                                                else zakoString("系统暂时不允许启动监控，请稍后重试"), Toast.LENGTH_LONG).show()
                                        } else {
                                            SystemMonitorService.stop(context)
                                            Toast.makeText(context, zakoString("监控通知已关闭"), Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF64B5F6), uncheckedThumbColor = Color.White.copy(0.5f), uncheckedTrackColor = Color.White.copy(0.1f))
                                )
                            }
                        }
                    }
                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFEF4444).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Speed, null, tint = Color(0xFFEF4444), modifier = Modifier.size(22.dp))
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    ZakoText("性能模式", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    ZakoText(if (s.performanceMode) "已开启：解锁满血性能" else "已关闭：正常调度", color = if (s.performanceMode) Color(0xFFEF4444) else Color.White.copy(0.5f), fontSize = 12.sp)
                                }
                                Switch(
                                    checked = s.performanceMode,
                                    enabled = !isChanging,
                                    onCheckedChange = { want ->
                                        changeCpu("性能模式已${if (want) "开启" else "关闭"}") {
                                            CpuInfoProvider.setPerformanceMode(want)
                                        }
                                    },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFFEF4444), uncheckedThumbColor = Color.White.copy(0.5f), uncheckedTrackColor = Color.White.copy(0.1f))
                                )
                            }
                        }
                    }
                    item { ZakoText("快捷档位", color = Color.White.copy(0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 4.dp)) }
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            QuickModeChip("省电", "🌱", s.currentGovernor == "powersave" && !s.performanceMode, Color(0xFF81C784), !isChanging, {
                                changeCpu("已切换到省电模式") {
                                    applyCpuPreset(false, "powersave", CpuInfoProvider::setPerformanceMode, CpuInfoProvider::setGovernor)
                                }
                            }, Modifier.weight(1f))
                            QuickModeChip("均衡", "⚖️", s.currentGovernor == "schedutil" && !s.performanceMode, Color(0xFF64B5F6), !isChanging, {
                                changeCpu("已切换到均衡模式") {
                                    applyCpuPreset(false, "schedutil", CpuInfoProvider::setPerformanceMode, CpuInfoProvider::setGovernor)
                                }
                            }, Modifier.weight(1f))
                            QuickModeChip("性能", "🚀", s.currentGovernor == "performance" || s.performanceMode, Color(0xFFEF4444), !isChanging, {
                                changeCpu("已切换到性能模式") {
                                    applyCpuPreset(true, "performance", CpuInfoProvider::setPerformanceMode, CpuInfoProvider::setGovernor)
                                }
                            }, Modifier.weight(1f))
                        }
                    }
                    item { ZakoText("调度器（当前：${s.currentGovernor}）", color = Color.White.copy(0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 12.dp)) }
                    if (s.availableGovernors.isEmpty()) {
                        item { GlassCard(modifier = Modifier.fillMaxWidth()) { ZakoText("未检测到可用调度器列表，可能是 HUI 内核未加载", color = Color.White.copy(0.5f), fontSize = 13.sp) } }
                    } else {
                        items(items = s.availableGovernors, key = { it }) { gov ->
                            GovernorRow(gov, gov == s.currentGovernor, !isChanging) {
                                changeCpu("已切换到 $gov") { CpuInfoProvider.setGovernor(gov) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CpuStatusCard(status: CpuInfoProvider.CpuStatus) {
    val accent = AppSettings.accentColor.color
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Thermostat, null, tint = accent, modifier = Modifier.size(24.dp))
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText(if (status.temperature > 0) "${"%.1f".format(status.temperature)}°C" else "温度未知", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    ZakoText("CPU 温度", color = Color.White.copy(0.5f), fontSize = 11.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    ZakoText(status.currentGovernor, color = accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                    ZakoText("当前调度器", color = Color.White.copy(0.5f), fontSize = 11.sp)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            if (status.cores.isNotEmpty()) {
                val bigCoreMaxMhz = status.bigCoreMaxFreq / 1000f
                val littleCoreMaxMhz = status.littleCoreMaxFreq / 1000f
                val isHeterogeneous = bigCoreMaxMhz > littleCoreMaxMhz * 1.2f
                status.cores.forEach { core ->
                    val isBig = isHeterogeneous && core.maxFreq >= status.bigCoreMaxFreq * 0.9f
                    val maxMhz = core.maxFreq / 1000f
                    val curMhz = core.curFreq / 1000f
                    val ratio = if (maxMhz > 0) (curMhz / maxMhz).coerceIn(0f, 1f) else 0f
                    val animatedRatio by animateFloatAsState(targetValue = ratio, animationSpec = spring(dampingRatio = 0.6f, stiffness = 300f), label = "core_${core.id}")
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        ZakoText("CPU${core.id}", color = Color.White.copy(0.6f), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp))
                        ZakoText(if (isBig) "大核" else "小核", color = if (isBig) Color(0xFFEF4444) else Color(0xFF64B5F6), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(36.dp))
                        Box(modifier = Modifier.weight(1f).height(10.dp).clip(CircleShape).background(Color.White.copy(0.1f))) {
                            Box(modifier = Modifier.fillMaxWidth(animatedRatio).height(10.dp).background(Brush.horizontalGradient(if (isBig) listOf(Color(0xFFEF4444).copy(0.6f), Color(0xFFEF4444)) else listOf(Color(0xFF64B5F6).copy(0.6f), Color(0xFF64B5F6)))))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        ZakoText("${curMhz.toInt()}M", color = Color.White.copy(0.75f), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(52.dp))
                    }
                }
            }
            if (!status.isKernelAvailable) {
                Spacer(modifier = Modifier.height(8.dp))
                ZakoText("⚠️ HUI 内核未接管，数据来自 sysfs，部分操作走 fallback", color = Color(0xFFFFC107), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun QuickModeChip(label: String, emoji: String, active: Boolean, accent: Color, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) 0.94f else 1f, spring(dampingRatio = 0.4f, stiffness = 600f), label = "quick_$label")
    val bgColor = if (active) accent.copy(alpha = 0.3f) else Color.White.copy(0.08f)
    Column(
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(16.dp)).background(bgColor)
            .then(if (active) Modifier.background(Brush.linearGradient(listOf(accent.copy(0.15f), Color.Transparent))) else Modifier)
            .clickable(enabled = enabled, interactionSource = interactionSource, indication = null) { onClick() }.padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ZakoText(emoji, fontSize = 22.sp)
        Spacer(modifier = Modifier.height(6.dp))
        ZakoText(label, color = if (active) accent else Color.White.copy(0.75f), fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun GovernorRow(governor: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val accent = AppSettings.accentColor.color
    val desc = when (governor) {
        "schedutil" -> "Android 首选，动态响应，均衡"
        "performance" -> "锁最高频，性能最强，耗电"
        "powersave" -> "锁最低频，最省电，卡"
        "ondemand" -> "按需调整，响应稍慢"
        "conservative" -> "渐进调整，省电优先"
        "interactive" -> "经典交互优先调度"
        "userspace" -> "由用户态手动控制"
        else -> "其他调度策略"
    }
    GlassCard(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.6f }, onClick = if (enabled) onClick else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(22.dp).clip(CircleShape).background(if (selected) accent else Color.White.copy(0.08f)), contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText(governor, color = if (selected) accent else Color.White, fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontFamily = FontFamily.Monospace)
                ZakoText(desc, color = Color.White.copy(0.5f), fontSize = 11.sp)
            }
        }
    }
}
