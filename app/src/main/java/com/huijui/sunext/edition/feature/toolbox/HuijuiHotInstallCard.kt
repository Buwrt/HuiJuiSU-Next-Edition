package com.huijui.sunext.edition.feature.toolbox

import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.HuiJuiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.selection.SelectionContainer
import com.huijui.sunext.edition.core.root.RootEngineVerifier
import com.huijui.sunext.edition.core.root.RootStatusRepository
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One loader path; never mutate cached root authorization from a UI guess. */
@Composable
fun HuijuiHotInstallCard(onFinished: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isRunning by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            if (!isRunning) {
                isRunning = true
                lastResult = null
                scope.launch {
                    try {
                        val loaded = HuiJuiManager.loadKernelModule(context)
                        val confirmed = withContext(Dispatchers.IO) { HuiJuiManager.isHuiJuiRunning() }
                        failed = !loaded || !confirmed
                        lastResult = if (!failed) "HUI 模块已加载（Root 能力独立检测）。"
                            else "加载失败：" + HuiJuiManager.lastError.ifBlank { "未检测到内核模块响应" }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failed = true
                        lastResult = "加载失败：" + (error.message ?: "未知错误")
                    } finally {
                        isRunning = false
                        RootStatusRepository.invalidate()
                    }
                    RootStatusRepository.refresh(force = true)
                    onFinished()
                }
            }
        }
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                ZakoText("加载 HUI LKM", color = AppSettings.accentColor.color, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                ZakoText(
                    lastResult ?: if (isRunning) "正在匹配并加载内核模块…" else "使用匹配的内置模块进行热加载，完成后检查引擎状态。",
                    color = if (failed && lastResult != null) Color(0xFFEF5350) else Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp, lineHeight = 18.sp
                )
            }
            if (isRunning) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(24.dp), color = AppSettings.accentColor.color, strokeWidth = 2.dp)
            }
        }
    }
}
