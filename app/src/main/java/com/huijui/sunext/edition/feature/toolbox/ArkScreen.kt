package com.huijui.sunext.edition.feature.toolbox

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.ArkSnapshotManager
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.effect.HuiSkeletonList
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.ui.layout.HuijuiLayout
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ArkScreen(onBack: () -> Unit, onAppearanceBackup: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var snapshots by remember { mutableStateOf<List<ArkSnapshotManager.SnapshotInfo>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<ArkSnapshotManager.SnapshotInfo?>(null) }

    suspend fun reload() {
        isLoading = true
        try {
            snapshots = ArkSnapshotManager.listSnapshots()
            loadError = ArkSnapshotManager.lastError
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = HuijuiLayout.ScreenHorizontal)) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onBack() }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, tint = Color.White)
                ZakoText("返回", color = Color.White.copy(alpha = 0.70f), fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText("配置方舟", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Light)
                    ZakoText("旧快照清单 · 仅查看与删除", color = Color.White.copy(0.6f), fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier.size(40.dp).clip(CircleShape)
                        .background(Color.White.copy(0.1f))
                        .clickable(enabled = !isLoading && !isProcessing) { scope.launch { reload() } },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Refresh, "刷新", tint = Color.White.copy(0.8f), modifier = Modifier.size(20.dp)) }
            }
            Spacer(modifier = Modifier.height(16.dp))
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ZakoText("旧格式恢复已停用", color = Color(0xFFFFC107), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    ZakoText(
                        "旧 .huiark 无法验证设备、Root 后端和模块兼容性，不能安全地一键迁移或回滚。不会从旧包导入授权缓存、模块、守护或启动设置。",
                        color = Color.White.copy(0.75f), fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ZakoText(
                        "界面设置请使用「设置 → 外观备份」；Root 授权与模块请在目标后端重新确认。",
                        color = Color.White.copy(0.6f), fontSize = 12.sp
                    )
                    onAppearanceBackup?.let { open ->
                        TextButton(onClick = open) {
                            ZakoText("打开外观备份", color = AppSettings.accentColor.color, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            ZakoText("历史快照 (${snapshots.size})", color = Color.White.copy(0.5f), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))

            when {
                isLoading -> HuiSkeletonList(modifier = Modifier.fillMaxSize().padding(top = 8.dp))
                snapshots.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ZakoText(loadError ?: "没有旧方舟快照", color = Color.White.copy(0.5f), fontSize = 14.sp)
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                    items(snapshots, key = { it.path }) { snapshot ->
                        ArkTimelineItem(snapshot = snapshot, onDelete = { pendingDelete = snapshot })
                    }
                }
            }
        }

        pendingDelete?.let { snap ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { ZakoText("删除旧快照", color = Color.White) },
                text = { ZakoText("删除后无法恢复，确定要移除 ${snap.fileName} 吗？", color = Color.White.copy(0.8f), fontSize = 13.sp) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDelete = null
                        scope.launch {
                            isProcessing = true
                            try {
                                val removed = ArkSnapshotManager.deleteSnapshot(snap.path)
                                Toast.makeText(context, if (removed) "旧快照已删除" else "删除失败，原文件可能仍然存在", Toast.LENGTH_LONG).show()
                                reload()
                            } finally {
                                isProcessing = false
                            }
                        }
                    }) { ZakoText("删除", color = Color(0xFFEF4444)) }
                },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { ZakoText("取消", color = Color.White.copy(0.6f)) } },
                containerColor = Color(0xFF1E1E1E)
            )
        }

        if (isProcessing) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(0.7f)), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AppSettings.accentColor.color)
            }
        }
    }
}

@Composable
private fun ArkTimelineItem(snapshot: ArkSnapshotManager.SnapshotInfo, onDelete: () -> Unit) {
    val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    val timeStr = remember(snapshot.timestamp) { if (snapshot.timestamp > 0) timeFormat.format(Date(snapshot.timestamp)) else "未知时间" }
    val accent = AppSettings.accentColor.color

    Row(modifier = Modifier.fillMaxWidth()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
            Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(accent))
            Box(modifier = Modifier.width(2.dp).height(80.dp).background(accent.copy(alpha = 0.2f)))
        }
        Spacer(modifier = Modifier.width(8.dp))
        GlassCard(modifier = Modifier.weight(1f)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF0EA5B7).copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Save, null, tint = Color(0xFF0EA5B7), modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        ZakoText(snapshot.fileName, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ZakoText("$timeStr · ${snapshot.sizeMb}", color = Color.White.copy(0.5f), fontSize = 11.sp)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    ZakoText("内容未验证 · 不支持恢复", color = Color.White.copy(0.5f), fontSize = 12.sp)
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, "删除旧快照", tint = Color(0xFFEF4444), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}
