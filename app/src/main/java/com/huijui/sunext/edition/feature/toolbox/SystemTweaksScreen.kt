package com.huijui.sunext.edition.feature.toolbox

import com.huijui.sunext.edition.core.ui.effect.HuiSkeletonList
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
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.SystemTweaksProvider
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun SystemTweaksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hostsStatus by remember { mutableStateOf<SystemTweaksProvider.HostsStatus?>(null) }
    var mountStatus by remember { mutableStateOf<SystemTweaksProvider.MountStatus?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isHostsBusy by remember { mutableStateOf(false) }
    var isMountBusy by remember { mutableStateOf(false) }
    var pendingHostsAction by remember { mutableStateOf<String?>(null) }
    var pendingRemount by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var pendingRemountAll by remember { mutableStateOf<Boolean?>(null) }

    suspend fun reload() {
        isLoading = true
        try {
            hostsStatus = withTimeoutOrNull(5000L) { withContext(Dispatchers.IO) { SystemTweaksProvider.getHostsStatus() } }
            mountStatus = withTimeoutOrNull(5000L) { withContext(Dispatchers.IO) { SystemTweaksProvider.getMountStatus() } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            hostsStatus = null
            mountStatus = null
            Toast.makeText(context, "系统状态读取失败，请确认 Root 授权后刷新", Toast.LENGTH_LONG).show()
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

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
                    ZakoText("系统魔改", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Light)
                    ZakoText("广告屏蔽 · 分区可写切换", color = Color.White.copy(0.6f), fontSize = 12.sp)
                }
                Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(0.1f)).clickable(enabled = !isLoading && !isHostsBusy && !isMountBusy) { scope.launch { reload() } }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Refresh, "刷新", tint = Color.White.copy(0.8f), modifier = Modifier.size(20.dp))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))

            if (isLoading) {
                HuiSkeletonList(modifier = Modifier.fillMaxSize().padding(top = 8.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(top = 20.dp, bottom = 40.dp)) {
                    item { ZakoText("广告屏蔽", color = Color.White.copy(0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp)) }
                    item {
                        val hs = hostsStatus
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF81C784).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Security, null, tint = Color(0xFF81C784), modifier = Modifier.size(22.dp))
                                }
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    ZakoText("hosts 广告屏蔽", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    ZakoText(
                                        if (hs?.available != true) "hosts 文件不可访问"
                                        else if (hs.isEnabled) "已启用 · 屏蔽 ${hs.adBlockDomainCount} 个广告域名"
                                        else "未启用 · 当前 ${hs.currentEntries} 条记录",
                                        color = if (hs?.isEnabled == true) Color(0xFF81C784) else Color.White.copy(0.5f), fontSize = 12.sp
                                    )
                                }
                                if (isHostsBusy) {
                                    CircularProgressIndicator(color = AppSettings.accentColor.color, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                } else {
                                    Switch(
                                        checked = hs?.isEnabled == true, enabled = hs?.available == true && !isMountBusy && !isHostsBusy,
                                        onCheckedChange = { want -> pendingHostsAction = if (want) "apply" else "restore" },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF81C784), uncheckedThumbColor = Color.White.copy(0.5f), uncheckedTrackColor = Color.White.copy(0.1f))
                                    )
                                }
                            }
                        }
                    }
                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, null, tint = Color(0xFFFFC107), modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                ZakoText("仅在 hosts 目录可写且支持原子替换时应用；会先保留原文件备份，不自动调整分区挂载状态。应用后需刷新网络缓存。", color = Color.White.copy(0.6f), fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                            ZakoText("分区可写状态", color = Color.White.copy(0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            ZakoText("一键全部 RW", color = AppSettings.accentColor.color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(enabled = !isMountBusy && !isHostsBusy && !isLoading) { pendingRemountAll = true }.padding(horizontal = 8.dp, vertical = 4.dp))
                            ZakoText("全部 RO", color = Color.White.copy(0.5f), fontSize = 12.sp, modifier = Modifier.clickable(enabled = !isMountBusy && !isHostsBusy && !isLoading) { pendingRemountAll = false }.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }

                    val ms = mountStatus
                    if (ms == null || ms.partitions.isEmpty()) {
                        item { GlassCard(modifier = Modifier.fillMaxWidth()) { ZakoText("未检测到可操作分区（可能需要先加载 HUI 内核或 root）", color = Color.White.copy(0.5f), fontSize = 13.sp) } }
                    } else {
                        items(items = ms.partitions, key = { it.path }) { part ->
                            PartitionRow(partition = part, isBusy = isMountBusy || isHostsBusy, onToggle = { wantWritable -> pendingRemount = part.path to wantWritable })
                        }
                    }

                    item {
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, null, tint = Color(0xFFFFC107), modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(10.dp))
                                ZakoText("分区 RW 为临时修改，重启后恢复只读。请勿在 RW 状态长时间挂载，误删系统文件可导致无法开机。", color = Color.White.copy(0.6f), fontSize = 11.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                }
            }
        }

        pendingHostsAction?.let { action ->
            val isApply = action == "apply"
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingHostsAction = null },
                title = { ZakoText(if (isApply) "启用广告屏蔽" else "还原原 hosts", color = Color.White) },
                text = {
                    ZakoText(
                        if (isApply) "将写入约 ${SystemTweaksProvider.getAdBlockDomainCount()} 个广告域名到 /system/etc/hosts。\n\n首次应用会自动备份原文件。修改可能影响部分依赖广告域名的 App，是否继续？"
                        else "将从备份还原原 hosts 文件，广告会重新出现，是否继续？",
                        color = Color.White.copy(0.85f), fontSize = 13.sp, lineHeight = 20.sp
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        if (isHostsBusy || isMountBusy) return@TextButton
                        pendingHostsAction = null
                        isHostsBusy = true
                        scope.launch {
                            try {
                                val result = withTimeoutOrNull(15000L) {
                                    withContext(Dispatchers.IO) {
                                        if (isApply) SystemTweaksProvider.applyHosts() else SystemTweaksProvider.restoreHosts()
                                    }
                                } ?: Result.failure(Exception("操作超时"))
                                Toast.makeText(context, result.getOrElse { it.message ?: "操作失败" }, if (result.isSuccess) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                                reload()
                            } finally { isHostsBusy = false }
                        }
                    }) { ZakoText(if (isApply) "确认启用" else "确认还原", color = if (isApply) Color(0xFF81C784) else Color(0xFFEF4444), fontWeight = FontWeight.Bold) }
                },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingHostsAction = null }) { ZakoText("取消", color = Color.White.copy(0.6f)) } },
                containerColor = Color(0xFF1E1E1E)
            )
        }

        pendingRemount?.let { (path, wantWritable) ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingRemount = null },
                title = { ZakoText(if (wantWritable) "切换为可写" else "切换为只读", color = if (wantWritable) Color(0xFFFFC107) else Color.White) },
                text = { ZakoText(if (wantWritable) "$path 将变为可写。这允许修改系统文件，但也意味着误操作风险增加。修改重启后失效，是否继续？" else "$path 将恢复只读，安全状态恢复，是否继续？", color = Color.White.copy(0.85f), fontSize = 13.sp, lineHeight = 20.sp) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        if (isHostsBusy || isMountBusy) return@TextButton
                        pendingRemount = null
                        isMountBusy = true
                        scope.launch {
                            try {
                                val ok = withTimeoutOrNull(8000L) { withContext(Dispatchers.IO) { SystemTweaksProvider.remount(path, wantWritable) } } ?: false
                                Toast.makeText(context, if (ok) "$path 已${if (wantWritable) "可写" else "只读"}" else "切换失败，请确认 root 权限", Toast.LENGTH_SHORT).show()
                                reload()
                            } finally { isMountBusy = false }
                        }
                    }) { ZakoText("确认", color = if (wantWritable) Color(0xFFFFC107) else Color.White, fontWeight = FontWeight.Bold) }
                },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingRemount = null }) { ZakoText("取消", color = Color.White.copy(0.6f)) } },
                containerColor = Color(0xFF1E1E1E)
            )
        }

        pendingRemountAll?.let { wantWritable ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { pendingRemountAll = null },
                title = { ZakoText(if (wantWritable) "⚠️ 全部切换为可写" else "全部恢复只读", color = if (wantWritable) Color(0xFFEF4444) else Color.White) },
                text = { ZakoText(if (wantWritable) "将尝试把 /system /vendor /product /system_ext 全部切换为可写。\n\n这是高风险操作，建议仅在必须修改系统文件时使用。重启后自动恢复只读，是否继续？" else "所有分区将恢复只读保护，是否继续？", color = Color.White.copy(0.85f), fontSize = 13.sp, lineHeight = 20.sp) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        if (isHostsBusy || isMountBusy) return@TextButton
                        pendingRemountAll = null
                        isMountBusy = true
                        scope.launch {
                            try {
                                val count = withTimeoutOrNull(20000L) { withContext(Dispatchers.IO) { SystemTweaksProvider.remountAll(wantWritable) } }
                                val message = if (count == null) "切换超时，部分分区可能已改变，请查看刷新后的状态"
                                    else if (count == 0) "未确认任何分区切换成功，请检查权限和文件系统支持"
                                    else "已确认 $count 个分区为${if (wantWritable) "可写" else "只读"}"
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                reload()
                            } finally { isMountBusy = false }
                        }
                    }) { ZakoText(if (wantWritable) "确认切换" else "确认", color = if (wantWritable) Color(0xFFEF4444) else Color.White, fontWeight = FontWeight.Bold) }
                },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { pendingRemountAll = null }) { ZakoText("取消", color = Color.White.copy(0.6f)) } },
                containerColor = Color(0xFF1E1E1E)
            )
        }
    }
}

@Composable
private fun PartitionRow(partition: SystemTweaksProvider.PartitionMount, isBusy: Boolean, onToggle: (Boolean) -> Unit) {
    val icon = if (partition.writable) Icons.Default.LockOpen else Icons.Default.Lock
    val color = if (partition.writable) Color(0xFFFFC107) else Color(0xFF64B5F6)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText(partition.path, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                ZakoText("${partition.fsType} · ${if (partition.writable) "可写" else "只读"}", color = color, fontSize = 11.sp)
            }
            Box(modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.15f)).clickable(enabled = !isBusy) { onToggle(!partition.writable) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                ZakoText(if (partition.writable) "切回只读" else "切换可写", color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
