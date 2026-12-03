package com.huijui.sunext.edition.feature.toolbox

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.SystemPatchManager
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 首页「系统补丁」卡片 —— 对齐 APatch / FolkPatch 的形态（未安装 / 安装按钮）。
 *
 * 注意这跟「内核补丁」是两层：内核补丁是刷进 boot 的 kpimg；
 * 系统补丁是释放到 /data/adb/apd 的 APD 用户态守护，提供 /system/bin/su
 * 兼容入口与 APM 系统模块。没有这层，APatch / FolkPatch 首页也会显示「未安装」。
 */
@Composable
fun SystemPatchCard(
    status: SystemPatchManager.Status,
    onStatusChanged: (SystemPatchManager.Status) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = AppSettings.accentColor.color
    var busy by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf<String>()) }

    val emit: suspend (String) -> Unit = { line ->
        withContext(Dispatchers.Main.immediate) { logs = (logs + line).takeLast(24) }
    }

    suspend fun refresh() {
        val next = SystemPatchManager.status(context)
        withContext(Dispatchers.Main.immediate) { onStatusChanged(next) }
    }

    fun runAction(install: Boolean) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                if (install) SystemPatchManager.install(context, emit)
                else SystemPatchManager.uninstall(context, emit)
            } catch (e: Exception) {
                emit("✘ 执行异常：${e.message}")
            }
            refresh()
            busy = false
        }
    }

    GlassCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZakoText(
                "系统补丁",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                val (icon, label, tint) = when (status.state) {
                    SystemPatchManager.State.INSTALLED ->
                        Triple(Icons.Default.CheckCircle, "已安装", accent)
                    SystemPatchManager.State.NEED_UPDATE ->
                        Triple(Icons.Default.SystemUpdate, "需更新", Color(0xFF00E5FF))
                    SystemPatchManager.State.NOT_INSTALLED ->
                        Triple(Icons.Default.Block, "未安装", Color.White.huiTertiary)
                    SystemPatchManager.State.UNAVAILABLE ->
                        Triple(Icons.Default.Block, "不可用", Color(0xFFFFB74D))
                    SystemPatchManager.State.INSTALLING ->
                        Triple(Icons.Default.SystemUpdate, "处理中…", Color(0xFF00E5FF))
                }
                Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                ZakoText(label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                when (status.state) {
                    SystemPatchManager.State.UNAVAILABLE -> Unit
                    SystemPatchManager.State.INSTALLED -> {
                        TextButton(onClick = { runAction(false) }, enabled = !busy) {
                            ZakoText("卸载", color = Color.White.huiTertiary, fontSize = 13.sp)
                        }
                        Button(
                            onClick = { runAction(true) }, enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
                        ) { ZakoText(if (busy) "处理中…" else "重新安装", fontSize = 13.sp) }
                    }
                    else -> Button(
                        onClick = { runAction(true) }, enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
                    ) {
                        ZakoText(
                            when {
                                busy -> "处理中…"
                                status.state == SystemPatchManager.State.NEED_UPDATE -> "更新"
                                else -> "安装"
                            },
                            fontSize = 13.sp
                        )
                    }
                }
            }

            ZakoText(
                "APD 用户态守护 · 提供 /system/bin/su 兼容入口与 APM 系统模块；" +
                    "与刷进 boot 的内核补丁（kpimg）是两层，互不替代。",
                color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp
            )
            if (status.detail.isNotEmpty()) {
                ZakoText(status.detail, color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp, lineHeight = 16.sp)
            }
            ZakoText(
                "⚠️ /data/adb/apd 为设备级共享路径，APatch / FolkPatch / 本应用会互相覆盖；" +
                    "内核补丁仍由本应用 hj1.* 专属密钥隔离，系统补丁做不到隔离。" +
                    "APD 二进制取自 APatch 官方 Release，不入库、不修改。",
                color = Color(0xFFFFB74D), fontSize = 10.sp, lineHeight = 15.sp
            )

            if (logs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    logs.takeLast(12).forEach { line ->
                        ZakoText(
                            line,
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 10.sp, lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    TextButton(onClick = { logs = emptyList() }) {
                        ZakoText("清空日志", color = accent, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
