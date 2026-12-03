package com.huijui.sunext.edition.feature.toolbox

import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.ui.language.HuiStrings
import com.huijui.sunext.edition.core.utils.AppSettings

@Composable
fun ToolScreen(
    onNavigateToConsole: () -> Unit, onNavigateToBackup: () -> Unit, onNavigateToCpu: () -> Unit,
    onNavigateToTweaks: () -> Unit, onNavigateToAudit: () -> Unit, onNavigateToApps: () -> Unit,
    onNavigateToHardware: () -> Unit, onNavigateToSensors: () -> Unit, onNavigateToScreenTest: () -> Unit,
    onNavigateToQuickAction: () -> Unit, onNavigateToPermissions: () -> Unit, onNavigateToArk: () -> Unit,
    onNavigateToHiding: () -> Unit, onNavigateToKernelModules: () -> Unit, onNavigateToHui: () -> Unit,
    onNavigateToCore: () -> Unit = {}
) {
    var query by rememberSaveable { mutableStateOf("") }
    val groups = listOf(
        "内核与诊断" to listOf(
            ToolItem("恋雪核心 v2.0Plus", "内置核心、能力检查与专属壁纸", Icons.Default.AutoAwesome, onNavigateToCore),
            ToolItem("HUI 模式", "加载 LKM、检查引擎与兼容性", Icons.Default.Memory, onNavigateToHui),
            ToolItem("内核模块", "查看构建目标与当前内核匹配", Icons.Default.DeveloperBoard, onNavigateToKernelModules),
            ToolItem("内核控制台", "HUI 配置、模块与内核日志", Icons.Default.Terminal, onNavigateToConsole)
        ),
        "日常管理" to listOf(
            ToolItem("快捷指令", "常用系统操作与重启选项", Icons.Default.Bolt, onNavigateToQuickAction),
            ToolItem("App 管理", "查看应用与执行批量操作", Icons.Default.Apps, onNavigateToApps),
            ToolItem("Root 审计", "检索授权与调用日志", Icons.Default.BugReport, onNavigateToAudit),
            ToolItem("权限审计", "查看应用权限与风险信息", Icons.Default.Shield, onNavigateToPermissions)
        ),
        "系统性能" to listOf(
            ToolItem("CPU 调度", "频率、调度器与运行状态", Icons.Default.Speed, onNavigateToCpu),
            ToolItem("系统调优", "按设备能力调整系统设置", Icons.Default.Tune, onNavigateToTweaks),
            ToolItem("分区备份", "备份前先检查分区与空间", Icons.Default.SaveAlt, onNavigateToBackup)
        ),
        "进阶管理" to listOf(
            ToolItem("方舟快照", "查看与删除旧快照", Icons.Default.Archive, onNavigateToArk),
            ToolItem("隐藏与清理", "隐藏名单 · 11 类痕迹 · 一键可逆恢复", Icons.Default.VisibilityOff, onNavigateToHiding)
        ),
        "设备与测试" to listOf(
            ToolItem("硬件信息", "处理器、内存与设备信息", Icons.Default.Info, onNavigateToHardware),
            ToolItem("传感器", "读取设备可用的传感器", Icons.Default.Sensors, onNavigateToSensors),
            ToolItem("屏幕测试", "检查屏幕显示与触控", Icons.Default.PhoneAndroid, onNavigateToScreenTest)
        )
    )
    val languageMode = HuiStrings.currentMode()
    val filteredGroups = groups.map { (group, tools) ->
        group to tools.filter {
            matchesToolQuery(query, group, it.title, it.subtitle) { label -> HuiStrings.tr(label, languageMode) }
        }
    }.filter { it.second.isNotEmpty() }
    val accent = AppSettings.accentColor.color
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 16.dp + LocalHuiTopContentPadding.current, bottom = 20.dp + LocalHuiBottomContentPadding.current),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "header") {
            Column {
                ZakoText("工具", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Light)
                Spacer(Modifier.height(4.dp))
                ZakoText("HUI TOOLBOX · " + filteredGroups.sumOf { it.second.size } + " 项工具", color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
            }
        }
        item(key = "search") {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                placeholder = { ZakoText("搜索工具、内核、备份…", color = Color.White.copy(alpha = 0.4f), fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.White.copy(alpha = 0.55f)) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "清空搜索", tint = Color.White.copy(alpha = 0.6f)) } },
                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, unfocusedBorderColor = Color.White.copy(alpha = 0.12f), cursorColor = accent)
            )
        }
        if (filteredGroups.isEmpty()) item(key = "empty") {
            ZakoText("没有找到相关工具，请换个关键词。", color = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(vertical = 24.dp))
        }
        filteredGroups.forEach { (title, tools) -> item(key = title) { ToolGroupCard(title, tools) } }
    }
}

data class ToolItem(val title: String, val subtitle: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
fun ToolGroupCard(title: String, items: List<ToolItem>) {
    Column {
        ZakoText(title, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column {
                items.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(color = Color.White.copy(alpha = 0.06f), modifier = Modifier.padding(start = 48.dp))
                    Row(Modifier.fillMaxWidth().clickable(onClick = item.onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).background(AppSettings.accentColor.color.copy(alpha = 0.12f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                            Icon(item.icon, null, tint = AppSettings.accentColor.color, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            ZakoText(item.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            ZakoText(item.subtitle, color = Color.White.copy(alpha = 0.46f), fontSize = 11.sp)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color.White.copy(alpha = 0.3f), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
