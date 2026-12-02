package com.huijui.sunext.edition.feature.toolbox

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.huijui.sunext.edition.core.ui.language.zakoString
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.huijui.sunext.edition.core.root.FlashGuard
import com.huijui.sunext.edition.core.root.FlashLogTranslator
import com.huijui.sunext.edition.core.root.HuijuiFlashManager
import com.huijui.sunext.edition.core.root.FlashFileStager
import com.huijui.sunext.edition.core.root.FlashImagePolicy
import com.huijui.sunext.edition.core.root.PartitionDetector
import com.huijui.sunext.edition.core.root.PartitionLayout
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.component.rememberIsLifecycleStarted
import com.huijui.sunext.edition.core.ui.component.rememberPausableInfiniteTransition
import com.huijui.sunext.edition.core.ui.effect.HuiMotion
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class PendingStatus { PENDING, PREPARING, FLASHING, SUCCESS, FAILED }

data class PendingImage(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val fileName: String,
    var detectedPartition: String? = null,
    var status: PendingStatus = PendingStatus.PENDING,
    var statusText: String = "等待中",
    var errorMsg: String = "",
    val sizeBytes: Long = 0L
)

@Composable
fun FlashScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var trainingMode by remember { mutableStateOf(true) }
    var advancedMode by remember { mutableStateOf(false) }
    var pendingImages by remember { mutableStateOf<List<PendingImage>>(emptyList()) }
    var isFlashing by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var overallStage by remember { mutableStateOf("") }
    var isDetecting by remember { mutableStateOf(false) }
    var guard by remember { mutableStateOf<FlashGuard.GuardSnapshot?>(null) }
    var partitionLayout by remember { mutableStateOf<PartitionLayout.Snapshot?>(null) }
    var isScanningPartitions by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }

    suspend fun refreshDevicePartitions(): PartitionLayout.Snapshot {
        isScanningPartitions = true
        partitionLayout = null
        guard = null
        try {
            val detected = withContext(Dispatchers.IO) { PartitionDetector.detect() }
            partitionLayout = detected
            guard = withContext(Dispatchers.IO) { FlashGuard.snapshot(context, detected) }
            return detected
        } finally {
            isScanningPartitions = false
        }
    }

    ObservePartitionResume {
        showConfirmDialog = false
        refreshKey++
    }
    // Re-read the device after returning from a picker and after a write completes.
    LaunchedEffect(isFlashing, refreshKey) {
        if (!isFlashing) refreshDevicePartitions()
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty() && !isFlashing && !isDetecting) {
            val newItems = uris.map { uri -> PendingImage(uri = uri, fileName = queryFileName(context, uri) ?: "unknown.img") }
            pendingImages = pendingImages + newItems
            isDetecting = true
            scope.launch {
                try {
                    val updated = pendingImages.map { item ->
                        if (item.detectedPartition != null) item
                        else {
                            val result = withContext(Dispatchers.IO) { detectPartition(context, item) }
                            item.copy(
                                detectedPartition = result.first,
                                statusText = if (result.first != null) "已识别：${result.first}" else "无法识别",
                                status = if (result.first != null) PendingStatus.PENDING else PendingStatus.FAILED,
                                errorMsg = result.second,
                                sizeBytes = result.third
                            )
                        }
                    }
                    pendingImages = updated
                } finally {
                    isDetecting = false
                }
            }
        }
    }

    val completedCount = pendingImages.count { it.status == PendingStatus.SUCCESS }
    val totalCount = pendingImages.size

    Box(modifier = Modifier.fillMaxSize()) {
        HuiFrostedScaffold(topBar = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Spacer(modifier = Modifier.height(HuiSpace.s))
                HuiTopBar(
                    title = "分区刷入",
                    subtitle = "FLASH · 智能识别 · 三层防护",
                    onBack = onBack
                )
                Spacer(modifier = Modifier.height(HuiSpace.s))
            }
        }) { topInset ->
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(start = 20.dp, top = topInset + 20.dp, end = 20.dp, bottom = 40.dp)) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFC107).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Security, null, tint = Color(0xFFFFC107), modifier = Modifier.size(22.dp))
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                ZakoText("训练模式", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                ZakoText(if (trainingMode) "只识别分区，不执行刷入" else "⚠️ 关闭训练，允许真实刷入", color = if (trainingMode) Color.White.copy(0.5f) else Color(0xFFEF4444), fontSize = 12.sp)
                            }
                            Switch(checked = trainingMode, enabled = !isFlashing && !isDetecting, onCheckedChange = { trainingMode = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFFFFC107), uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFFEF4444)))
                        }
                    }
                }
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFEF4444).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Warning, null, tint = Color(0xFFEF4444), modifier = Modifier.size(22.dp))
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                ZakoText("高级模式", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                ZakoText(if (advancedMode) "已开启：增加风险提示，安全拦截仍生效" else "关闭：安全拦截始终生效", color = if (advancedMode) Color(0xFFEF4444) else Color.White.copy(0.5f), fontSize = 12.sp)
                            }
                            Switch(checked = advancedMode, enabled = !isFlashing && !isDetecting, onCheckedChange = { advancedMode = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFFEF4444), uncheckedThumbColor = Color.White.copy(0.5f), uncheckedTrackColor = Color.White.copy(0.1f)))
                        }
                    }
                }
                item { GuardCard(guard) }
                item {
                    PartitionDetectionCard(
                        snapshot = partitionLayout,
                        scanning = isScanningPartitions,
                        canRefresh = !isFlashing && !isDetecting && !isScanningPartitions,
                        onRefresh = { refreshKey++ }
                    )
                }
                if (isFlashing && totalCount > 0) item { TotalProgressCard(completed = completedCount, total = totalCount, stage = overallStage) }
                item { AddImageCard(enabled = !isFlashing && !isDetecting, onClick = { if (!isFlashing && !isDetecting) imagePicker.launch(arrayOf("application/octet-stream", "application/x-raw-disk-image", "*/*")) }) }
                if (pendingImages.isNotEmpty()) {
                    item { ZakoText("待刷入 (${pendingImages.size})", color = Color.White.copy(0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
                    items(items = pendingImages, key = { it.id }) { item ->
                        PendingImageCard(item = item, layout = partitionLayout, scanning = isScanningPartitions, canRemove = !isFlashing && !isDetecting, onRemove = { if (!isFlashing && !isDetecting) pendingImages = pendingImages - item })
                    }
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        ActionButton(
                            trainingMode = trainingMode, isFlashing = isFlashing, isDetecting = isDetecting,
                            canExecute = trainingMode || (!isScanningPartitions && guard?.canFlash == true && pendingImages.all { imageTargetError(it, partitionLayout) == null }),
                            onClick = {
                                if (isFlashing || isDetecting) return@ActionButton
                                if (trainingMode) {
                                    isDetecting = true
                                    scope.launch {
                                        try {
                                            val cleared = pendingImages.map { it.copy(detectedPartition = null, status = PendingStatus.PENDING, statusText = "检测中", errorMsg = "") }
                                            pendingImages = cleared
                                            val done = cleared.map { item ->
                                                val r = withContext(Dispatchers.IO) { detectPartition(context, item) }
                                                item.copy(detectedPartition = r.first, status = if (r.first != null) PendingStatus.PENDING else PendingStatus.FAILED, statusText = if (r.first != null) "已识别：${r.first}" else "无法识别", errorMsg = r.second, sizeBytes = r.third)
                                            }
                                            pendingImages = done
                                            Toast.makeText(context, zakoString("训练完成，共 ${done.size} 个文件已识别"), Toast.LENGTH_SHORT).show()
                                        } finally {
                                            isDetecting = false
                                        }
                                    }
                                } else {
                                    isDetecting = true
                                    scope.launch {
                                        try {
                                            val detected = refreshDevicePartitions()
                                            val blocked = pendingImages.firstNotNullOfOrNull { imageTargetError(it, detected) }
                                                ?: guard?.blockReason
                                            if (blocked == null && guard?.canFlash == true) showConfirmDialog = true
                                            else Toast.makeText(context, blocked ?: "设备状态尚未确认，请刷新后重试", Toast.LENGTH_LONG).show()
                                        } finally {
                                            isDetecting = false
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }

        if (showConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showConfirmDialog = false },
                title = { ZakoText(if (advancedMode) "⚠️ 高级模式刷入" else "⚠️ 确认刷入", color = Color(0xFFEF4444)) },
                text = {
                    ZakoText(buildString {
                        if (advancedMode) { appendLine("⚠️ 高级模式已开启，内核及分区安全拦截仍然生效。"); appendLine() }
                        appendLine("将向以下 ${pendingImages.size} 个分区写入镜像：")
                        pendingImages.forEach { image ->
                            val target = image.detectedPartition?.let { partitionLayout?.resolve(it)?.entry }
                            appendLine("· ${image.fileName} → ${target?.path ?: "目标不可用"}")
                        }
                        appendLine()
                        appendLine("刷入前会绑定当前槽位和设备节点并完整备份；批次失败会按相反顺序回滚所有已触及分区。")
                        append("内核版本一致不等于机型/固件兼容；只使用本机当前固件镜像。vendor_boot 和 dtbo 暂不开放直接刷入。")
                    }, color = Color.White.copy(0.85f), fontSize = 13.sp, lineHeight = 20.sp)
                },
                confirmButton = {
                    TextButton(enabled = !isScanningPartitions && guard?.canFlash == true && pendingImages.all { imageTargetError(it, partitionLayout) == null }, onClick = {
                        showConfirmDialog = false
                        isFlashing = true
                        overallStage = "开始刷入…"
                        pendingImages = pendingImages.map { it.copy(status = PendingStatus.PENDING, statusText = "等待中", errorMsg = "") }
                        scope.launch {
                            val preflight = withContext(Dispatchers.IO) { FlashGuard.preflightEnvironment(context, advancedMode) }
                            if (!preflight.passed) {
                                pendingImages = pendingImages.map { it.copy(status = PendingStatus.FAILED, statusText = "环境预检失败", errorMsg = preflight.errors.joinToString("; ")) }
                                isFlashing = false
                                return@launch
                            }
                            val tasks = pendingImages.map {
                                HuijuiFlashManager.FlashTask(uri = it.uri, fileName = it.fileName, taskId = it.id)
                            }
                            val results = HuijuiFlashManager.flashMultipleImages(
                                context = context, tasks = tasks, advancedMode = advancedMode,
                                onTranslated = { translated ->
                                    scope.launch(Dispatchers.Main) {
                                        when (translated) {
                                            is FlashLogTranslator.TranslatedLine.Text -> { overallStage = translated.text; updatePendingStatus(pendingImages, translated.text)?.let { pendingImages = it } }
                                            is FlashLogTranslator.TranslatedLine.Progress -> overallStage = translated.text
                                            is FlashLogTranslator.TranslatedLine.Result -> overallStage = translated.message
                                            else -> {}
                                        }
                                    }
                                }
                            )
                            withContext(Dispatchers.Main) {
                                val resultMap = results.associateBy { it.taskId }
                                pendingImages = pendingImages.map { img ->
                                    val r = resultMap[img.id]
                                    if (r == null) img
                                    else img.copy(status = if (r.success) PendingStatus.SUCCESS else PendingStatus.FAILED, statusText = if (r.success) "刷入成功" else "刷入失败", errorMsg = if (r.success) "" else r.log.take(120))
                                }
                                isFlashing = false
                                overallStage = ""
                                val ok = results.count { it.success }
                                Toast.makeText(context, zakoString("完成 $ok/${results.size}"), Toast.LENGTH_LONG).show()
                            }
                        }
                    }) { ZakoText(if (advancedMode) "高级模式确认" else "确认刷入", color = Color(0xFFEF4444), fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton(onClick = { showConfirmDialog = false }) { ZakoText("取消", color = Color.White.copy(0.6f)) } },
                containerColor = Color(0xFF1E1E1E)
            )
        }
    }
}

/** 实时护栏：用户选镜像之前就知道「现在能不能刷」。 */
@Composable
private fun GuardCard(snapshot: FlashGuard.GuardSnapshot?) {
    val ok = snapshot?.canFlash == true
    val tint = if (snapshot == null) Color.White.copy(0.5f) else if (ok) Color(0xFF81C784) else Color(0xFFEF4444)

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (ok) Icons.Default.Security else Icons.Default.Warning,
                    null,
                    tint = tint,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText(
                    if (snapshot == null) "正在检查环境…" else if (ok) "环境检查通过" else "当前不可刷入",
                    color = if (ok) Color.White else tint,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(3.dp))
                val s = snapshot
                val detail = if (s == null) {
                    "正在读取设备状态…"
                } else {
                    buildString {
                        append("电量 ${s.batteryPercent}%")
                        if (s.slotSuffix.isNotBlank()) append(" · 槽位 ${s.slotSuffix}")
                        append(if (s.backupWritable) " · 备份可写" else " · 备份目录不可写")
                    }
                }
                ZakoText(detail, color = Color.White.copy(0.55f), fontSize = 12.sp)
                if (snapshot?.blockReason != null) {
                    Spacer(modifier = Modifier.height(3.dp))
                    ZakoText(snapshot.blockReason, color = tint, fontSize = 11.5.sp)
                }
            }
        }
    }
}

/** Refresh when an activity resumes; callers also perform one initial read. */
@Composable
internal fun ObservePartitionResume(onResume: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val currentAction by rememberUpdatedState(onResume)
    DisposableEffect(owner) {
        var hasLeftForeground = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) hasLeftForeground = true
            if (event == Lifecycle.Event.ON_RESUME && hasLeftForeground) {
                hasLeftForeground = false
                currentAction()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

@Composable
internal fun PartitionDetectionCard(
    snapshot: PartitionLayout.Snapshot?,
    scanning: Boolean,
    canRefresh: Boolean,
    onRefresh: () -> Unit
) {
    val accent = AppSettings.accentColor.color
    var showLogical by remember { mutableStateOf(false) }
    val detectedTime = remember(snapshot?.scannedAtMs) {
        snapshot?.scannedAtMs?.let { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it)) }
    }
    val logical = snapshot?.entries.orEmpty().filter { it.logical }
        .distinctBy { it.name to it.canonicalPath }.sortedBy { it.name }
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText("设备分区检测", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    ZakoText(
                        when {
                            scanning -> "正在扫描设备节点…"
                            snapshot == null -> "等待检测"
                            snapshot.error != null -> "检测未完成"
                            else -> "已读取本机分区布局 · $detectedTime"
                        }, color = Color.White.copy(0.55f), fontSize = 11.sp
                    )
                }
                if (scanning) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else {
                    TextButton(enabled = canRefresh, onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, "刷新分区", tint = if (canRefresh) accent else Color.White.copy(0.3f), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        ZakoText("重新检测", color = if (canRefresh) accent else Color.White.copy(0.3f), fontSize = 11.sp)
                    }
                }
            }
            if (!scanning && snapshot != null) {
                snapshot.error?.let { ZakoText(it, color = Color(0xFFEF4444), fontSize = 11.sp, lineHeight = 16.sp) }
                val slot = snapshot.slot
                ZakoText(
                    when (slot) { null -> "启动槽位：无法确认"; "" -> "启动布局：非 A/B"; else -> "启动布局：A/B · 当前槽位 $slot" },
                    color = Color.White.copy(0.75f), fontSize = 12.sp
                )
                ZakoText(
                    "动态分区：${partitionFlag(snapshot.dynamicPartitions)} · Virtual A/B：${partitionFlag(snapshot.virtualAb)}",
                    color = Color.White.copy(0.55f), fontSize = 11.sp
                )
                listOf("boot", "init_boot", "vendor_boot", "dtbo").forEach { name ->
                    val resolved = snapshot.resolve(name)
                    val entry = resolved.entry
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ZakoText(
                            if (entry == null) "$name · 不可用" else "$name · ${partitionCapacity(entry.sizeBytes)} · ${partitionAccess(entry.readOnly)}",
                            color = if (entry == null) Color.White.copy(0.45f) else Color.White.copy(0.85f),
                            fontSize = 11.sp, fontWeight = FontWeight.Medium
                        )
                        ZakoText(entry?.path ?: resolved.error ?: "未检测到准确设备节点", color = Color.White.copy(0.4f), fontSize = 10.sp, lineHeight = 14.sp)
                    }
                }
                if (logical.isNotEmpty()) {
                    TextButton(onClick = { showLogical = !showLogical }, contentPadding = PaddingValues(0.dp)) {
                        ZakoText("${if (showLogical) "收起" else "查看"}逻辑映射（${logical.size}）", color = accent, fontSize = 11.sp)
                    }
                    if (showLogical) {
                        logical.forEach { entry ->
                            ZakoText("${entry.name} · ${partitionCapacity(entry.sizeBytes)}\n${entry.path}", color = Color.White.copy(0.5f), fontSize = 10.sp, lineHeight = 14.sp)
                        }
                    }
                }
                ZakoText("逻辑分区仅用于查看布局，super / system / vendor 等系统分区不开放刷入。", color = Color.White.copy(0.45f), fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

private fun partitionFlag(value: Boolean?): String = when (value) { true -> "已检测到"; false -> "未启用"; null -> "未知" }
internal fun partitionCapacity(bytes: Long): String = if (bytes > 0) "${bytes / 1024 / 1024} MiB" else "容量未知"
internal fun partitionAccess(readOnly: Boolean?): String = when (readOnly) { true -> "只读"; false -> "可读写"; null -> "读写状态未知" }

private fun imageTargetError(image: PendingImage, layout: PartitionLayout.Snapshot?): String? {
    val partition = image.detectedPartition ?: return "镜像尚未识别"
    if (layout == null) return "设备分区尚未检测"
    layout.error?.let { return it }
    val resolution = layout.resolve(partition)
    val target = resolution.entry ?: return resolution.error ?: "本机没有对应目标分区"
    if (target.logical) return "逻辑分区不支持直接刷入"
    if (target.readOnly == true) return "目标分区处于只读状态"
    if (target.readOnly == null) return "无法确认目标分区读写状态"
    if (image.sizeBytes <= 0 || target.sizeBytes <= 0) return "镜像或分区容量无法确认"
    if (image.sizeBytes > target.sizeBytes) return "镜像超过目标分区容量"
    if (partition == "vendor_boot" || partition == "dtbo") return "已识别分区；机型与固件身份尚未验证，暂不开放直接刷入"
    return null
}

@Composable
private fun TotalProgressCard(completed: Int, total: Int, stage: String) {
    val accent = AppSettings.accentColor.color
    val targetProgress = if (total > 0) completed.toFloat() / total else 0f
    val progress by animateFloatAsState(targetProgress, if (HuiMotion.disabled()) snap() else spring(dampingRatio = 0.6f, stiffness = 200f * HuiMotion.speed() * HuiMotion.speed()), label = "totalProgress")
    val infinite = rememberPausableInfiniteTransition(label = "progressRotate")
    val rotate by infinite.animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "rotate")
    val breath by infinite.animateFloat(0.95f, 1.05f, infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Box(modifier = Modifier.size(64.dp).graphicsLayer { rotationZ = rotate; scaleX = breath; scaleY = breath }.background(Brush.sweepGradient(listOf(accent.copy(alpha = 0.5f), Color.Transparent, Color.Transparent, accent.copy(alpha = 0.5f))), CircleShape))
                Box(modifier = Modifier.size(56.dp).clip(CircleShape).background(Color(0xFF1A1A1A)))
                Column(horizontalAlignment = Alignment.CenterHorizontally) { ZakoText("$completed", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black); ZakoText("/ $total", color = Color.White.copy(0.5f), fontSize = 10.sp) }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText("刷入中", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                ZakoText(if (stage.isNotBlank()) stage else "准备中…", color = Color.White.copy(0.8f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.height(8.dp))
                Box(modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(0.1f))) { Box(modifier = Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(Brush.horizontalGradient(listOf(accent.copy(0.6f), accent)))) }
            }
        }
    }
}

@Composable
private fun PendingImageCard(item: PendingImage, layout: PartitionLayout.Snapshot?, scanning: Boolean, canRemove: Boolean, onRemove: () -> Unit) {
    val isActive = item.status == PendingStatus.FLASHING || item.status == PendingStatus.PREPARING
    val isSuccess = item.status == PendingStatus.SUCCESS
    val isFailed = item.status == PendingStatus.FAILED
    val motionDisabled = HuiMotion.disabled() || !rememberIsLifecycleStarted()
    val motionSpeed = HuiMotion.speed()
    val statusColor = when (item.status) { PendingStatus.PENDING -> Color(0xFF64B5F6); PendingStatus.PREPARING -> Color(0xFFFFC107); PendingStatus.FLASHING -> AppSettings.accentColor.color; PendingStatus.SUCCESS -> Color(0xFF81C784); PendingStatus.FAILED -> Color(0xFFEF4444) }
    val statusIcon = when (item.status) { PendingStatus.PENDING -> Icons.Default.Memory; PendingStatus.PREPARING -> Icons.Default.Security; PendingStatus.FLASHING -> Icons.Default.PlayArrow; PendingStatus.SUCCESS -> Icons.Default.CheckCircle; PendingStatus.FAILED -> Icons.Default.Error }
    val infinite = rememberPausableInfiniteTransition(label = "card_${item.fileName}")
    val rotateBorder by if (isActive) { infinite.animateFloat(0f, 360f, infiniteRepeatable(tween(2500, easing = LinearEasing)), label = "rotateBorder") } else remember { mutableStateOf(0f) }
    val iconBreath by if (isActive) { infinite.animateFloat(1f, 1.15f, infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "iconBreath") } else remember { mutableStateOf(1f) }
    val textAlpha by if (isActive) { infinite.animateFloat(0.5f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "textAlpha") } else remember { mutableStateOf(1f) }
    val successScale = remember { Animatable(1f) }
    LaunchedEffect(isSuccess, motionDisabled, motionSpeed) {
        successScale.snapTo(1f)
        if (isSuccess && !motionDisabled) {
            successScale.animateTo(1.06f, spring(dampingRatio = 0.3f, stiffness = 500f * motionSpeed * motionSpeed))
            successScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 300f * motionSpeed * motionSpeed))
        }
    }
    val shakeOffset = remember { Animatable(0f) }
    LaunchedEffect(isFailed, motionDisabled, motionSpeed) {
        shakeOffset.snapTo(0f)
        if (isFailed && !motionDisabled) {
            listOf(10f, -10f, 6f, -6f, 3f, -3f, 0f).forEach { target ->
                shakeOffset.animateTo(target, tween(HuiMotion.duration(40)))
            }
        }
    }
    val glowAlpha = remember { Animatable(0f) }
    LaunchedEffect(isSuccess, motionDisabled, motionSpeed) {
        glowAlpha.snapTo(0f)
        if (isSuccess && !motionDisabled) {
            glowAlpha.animateTo(0.5f, tween(HuiMotion.duration(300)))
            glowAlpha.animateTo(0f, tween(HuiMotion.duration(700)))
        }
    }
    Box(modifier = Modifier.graphicsLayer { translationX = shakeOffset.value; scaleX = successScale.value; scaleY = successScale.value }) {
        if (glowAlpha.value > 0.01f) { Box(modifier = Modifier.matchParentSize().background(Brush.radialGradient(listOf(Color(0xFF81C784).copy(alpha = glowAlpha.value), Color.Transparent)), RoundedCornerShape(AppSettings.cardCornerRadius.dp))) }
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Box {
                if (isActive) { Box(modifier = Modifier.matchParentSize().graphicsLayer { rotationZ = rotateBorder }.background(Brush.sweepGradient(listOf(statusColor.copy(alpha = 0.35f), Color.Transparent, Color.Transparent, Color.Transparent, statusColor.copy(alpha = 0.35f))), RoundedCornerShape(AppSettings.cardCornerRadius.dp))) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    Box(modifier = Modifier.size(40.dp).graphicsLayer { scaleX = if (isActive) iconBreath else 1f; scaleY = if (isActive) iconBreath else 1f }.clip(RoundedCornerShape(10.dp)).background(statusColor.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                        if (isActive) { CircularProgressIndicator(color = statusColor, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp)) } else { Icon(statusIcon, null, tint = statusColor, modifier = Modifier.size(20.dp)) }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        ZakoText(item.fileName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ZakoText(if (item.errorMsg.isNotBlank()) item.errorMsg else item.statusText, color = statusColor.copy(alpha = if (isActive) textAlpha else 1f), fontSize = 11.sp, fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (item.detectedPartition != null) {
                            val target = layout?.resolve(item.detectedPartition!!)?.entry
                            val reason = imageTargetError(item, layout)
                            ZakoText(
                                if (scanning) "目标：正在重新检测…" else target?.let { "目标：${it.path} · ${partitionCapacity(it.sizeBytes)}" } ?: "目标：${reason ?: "不可用"}",
                                color = Color.White.copy(0.55f), fontSize = 10.sp, lineHeight = 14.sp
                            )
                            if (!scanning && target != null && reason != null) ZakoText(reason, color = Color(0xFFFFC107), fontSize = 10.sp, lineHeight = 14.sp)
                        }
                    }
                    if (canRemove) { Box(modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0xFFEF4444).copy(alpha = 0.15f)).clickable { onRemove() }, contentAlignment = Alignment.Center) { Icon(Icons.Default.Delete, "移除", tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp)) } }
                }
            }
        }
    }
}

private fun updatePendingStatus(list: List<PendingImage>, translatedText: String): List<PendingImage>? {
    val flashingMatch = Regex("正在刷入\\s+(\\S+)").find(translatedText)
    val backupMatch = Regex("正在备份\\s+(\\S+)").find(translatedText)
    val target = flashingMatch?.groupValues?.getOrNull(1) ?: backupMatch?.groupValues?.getOrNull(1) ?: return null
    val isFlashing = flashingMatch != null
    val newStatus = if (isFlashing) PendingStatus.FLASHING else PendingStatus.PREPARING
    val newText = if (isFlashing) "正在刷入…" else "正在备份…"
    return list.map { if (it.detectedPartition == target) it.copy(status = newStatus, statusText = newText) else it }
}

private suspend fun detectPartition(context: android.content.Context, item: PendingImage): Triple<String?, String, Long> = withContext(Dispatchers.IO) {
    val cacheDir = File(context.cacheDir, "flash_detect").apply { mkdirs() }
    val localFile = try {
        File.createTempFile("hui-detect-", ".img", cacheDir)
    } catch (failure: Exception) {
        return@withContext Triple(null, "无法创建检测临时文件：${failure.message ?: "请重试"}", 0L)
    }
    try {
        context.contentResolver.openInputStream(item.uri)?.use { input ->
            localFile.outputStream().use { output -> FlashFileStager.copyBounded(input, output) }
        } ?: return@withContext Triple(null, "无法读取所选镜像", 0L)
        val targetPartition = FlashImagePolicy.classify(localFile)
        Triple(targetPartition, if (targetPartition == null) "镜像头无效、内容截断或格式不支持" else "", localFile.length())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        Triple(null, "检测失败：${e.message}", 0L)
    } finally {
        localFile.delete()
    }
}
@Composable
private fun AddImageCard(enabled: Boolean, onClick: () -> Unit) {
    val accent = AppSettings.accentColor.color
    GlassCard(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.5f }, onClick = if (enabled) onClick else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Add, null, tint = accent, modifier = Modifier.size(28.dp)) }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText("选择 IMG 镜像", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                ZakoText("支持多选 · boot / init_boot / vendor_boot / dtbo", color = Color.White.copy(0.5f), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ActionButton(trainingMode: Boolean, isFlashing: Boolean, isDetecting: Boolean, canExecute: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed && !HuiMotion.disabled()) 0.96f else 1f, if (HuiMotion.disabled()) snap() else spring(dampingRatio = 0.4f, stiffness = 600f * HuiMotion.speed() * HuiMotion.speed()), label = "actionScale")
    val accent = if (trainingMode) Color(0xFFFFC107) else Color(0xFFEF4444)
    val label = when { isFlashing -> "刷入中…"; isDetecting -> "检测中…"; trainingMode -> "重新训练检测"; else -> "执行刷入" }
    val enabled = !isFlashing && !isDetecting && canExecute
    Box(modifier = Modifier.fillMaxWidth().height(56.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(RoundedCornerShape(28.dp)).background(accent.copy(alpha = if (enabled) 0.9f else 0.4f)).clickable(enabled = enabled, interactionSource = interactionSource, indication = null) { onClick() }, contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isFlashing || isDetecting) { CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp)) } else { Icon(if (trainingMode) Icons.Default.Security else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
            Spacer(modifier = Modifier.width(8.dp))
            ZakoText(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex) else null
            } else null
        }
    } catch (_: Exception) { null }
}
