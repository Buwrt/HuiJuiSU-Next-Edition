package com.huijui.sunext.edition.feature.toolbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.huijui.sunext.edition.core.root.KoMatrix
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiAlpha
import com.huijui.sunext.edition.core.ui.design.HuiError
import com.huijui.sunext.edition.core.ui.design.HuiLoading
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings

/**
 * 内核模块矩阵。
 *
 * 目的很直接：让「到底支持哪些内核」这件事**在界面上可查**。
 * 之前 8 个 .ko 全藏在 assets 里，用户唯一的反馈渠道是"刷完没效果"。
 */
@Composable
fun KernelModulesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val accent = AppSettings.accentColor.color

    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val snapshot by produceState<KoMatrix.Snapshot?>(initialValue = null, context, attempt) {
        value = null
        error = null
        try { value = KoMatrix.snapshot(context) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "内核模块读取失败" }
    }

    HuiFrostedScaffold(
        topBar = {
            Box(modifier = Modifier.padding(horizontal = HuiSpace.s)) {
                HuiTopBar(
                    title = "内核模块", subtitle = "KERNEL MODULES", onBack = onBack,
                    trailing = {
                        TextButton(enabled = snapshot != null || error != null, onClick = { attempt++ }) {
                            Text("重新读取", color = accent)
                        }
                    }
                )
            }
        }
    ) { topInset ->
        error?.let { message ->
            HuiError(message = message, modifier = Modifier.padding(horizontal = HuiSpace.screen).padding(top = topInset), onRetry = { attempt++ })
            return@HuiFrostedScaffold
        }
        val snap = snapshot
        if (snap == null) {
            HuiLoading(modifier = Modifier.padding(top = topInset + 60.dp), text = "正在读取内置模块")
            return@HuiFrostedScaffold
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = HuiSpace.screen),
            contentPadding = PaddingValues(top = topInset + HuiSpace.s, bottom = HuiSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(HuiSpace.s)
        ) {
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val matched = snap.matchedEntry
                            Icon(
                                if (matched != null) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                null,
                                tint = if (matched != null) Color(0xFF81C784) else Color(0xFFFFC107)
                            )
                            Spacer(Modifier.width(HuiSpace.m))
                            Column(modifier = Modifier.weight(1f)) {
                                ZakoText(
                                    if (matched != null) "已找到通过校验的兼容模块" else "没有通过兼容校验的模块",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(Modifier.height(2.dp))
                                ZakoText(
                                    snap.kernelRelease.ifBlank { "未知内核" },
                                    color = Color.White.huiSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.height(HuiSpace.m))
                        Row {
                            ZakoText("判定分支", color = Color.White.huiTertiary, fontSize = 11.sp)
                            Spacer(Modifier.width(HuiSpace.s))
                            ZakoText(
                                snap.currentBranch ?: "无",
                                color = if (snap.currentBranch != null) accent else Color(0xFFFF6B6B),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            item {
                ZakoText(
                    "${snap.entries.size} 个模块条目 · 其中 ${snap.entries.count { it.available }} 个文件可用",
                    color = Color.White.huiTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )
            }

            items(items = snap.entries, key = { it.assetName }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (entry.matched) accent.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.04f),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Memory,
                        null,
                        tint = if (entry.matched) accent else Color.White.copy(alpha = 0.30f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(HuiSpace.m))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZakoText(
                                entry.branch,
                                color = if (entry.matched) accent else Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (entry.matched) FontWeight.Bold else FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(HuiSpace.s))
                            ZakoText(
                                if (entry.available) "${entry.sizeBytes / 1024} KiB" else "未附带",
                                color = Color.White.copy(alpha = HuiAlpha.TERTIARY),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        ZakoText(
                            entry.vermagic ?: if (entry.available) "vermagic 读取失败" else "需要完成目标构建",
                            color = Color.White.copy(alpha = 0.28f),
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        entry.warning?.let { warning ->
                            Spacer(Modifier.height(4.dp))
                            ZakoText(warning, color = Color(0xFFFFC107), fontSize = 10.sp)
                        }
                    }
                    if (entry.matched) {
                        ZakoText("匹配", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            item {
                ZakoText(
                    "说明：Android 版本与文件名不能证明可加载。模块仍需满足设备架构、实际 KMI、" +
                        "vermagic、符号版本与签名要求。匹配仅表示静态预检通过，最终结果以内核加载诊断为准。",
                    color = Color.White.huiTertiary,
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(top = HuiSpace.s, start = 4.dp, end = 4.dp)
                )
            }
        }
    }
}
