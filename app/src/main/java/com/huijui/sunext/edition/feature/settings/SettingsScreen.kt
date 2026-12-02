package com.huijui.sunext.edition.feature.settings

import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import androidx.compose.runtime.rememberCoroutineScope
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.BuildConfig
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.R
import com.huijui.sunext.edition.core.root.EnvironmentPurge
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.design.HuiIconBadge
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.ui.language.zakoString
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 设置中心。
 *
 * 视觉上对齐新的设计系统（同 Home / 超管 / 内核模块）：
 * 标题降到 26sp Light + 等宽副标题，行首图标改成圆角图标砖，
 * 次级文字统一走 [huiSecondary] / [huiTertiary]，不再各写一个 alpha。
 *
 * 另外把底部内边距从 120dp 改成 20dp —— 底部导航栏的让位已经在 MainActivity
 * 统一预留过了，这里再加一次就是一大片空白。
 */
@Composable
fun SettingsScreen(
    onNavigateToTheme: () -> Unit = {},
    onNavigateToLanguage: () -> Unit = {},
    onNavigateToKernelModules: () -> Unit = {},
    onNavigateToEffects: () -> Unit = {},
    onNavigateToAbout: () -> Unit = {},
    onNavigateToCore: () -> Unit = {},
    onNavigateToDiagnostics: () -> Unit = {},
    onNavigateToCrashLog: () -> Unit = {},
    onNavigateToAppearanceBackup: () -> Unit = {},
    onNavigateToMigrationCheck: () -> Unit = {}
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var showResetDialog by remember { mutableStateOf(false) }
    var isResetting by remember { mutableStateOf(false) }
    val accent = AppSettings.accentColor.color

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = HuiSpace.screen),
            contentPadding = PaddingValues(top = HuiSpace.contentTop + LocalHuiTopContentPadding.current, bottom = HuiSpace.contentBottom + LocalHuiBottomContentPadding.current),
            verticalArrangement = Arrangement.spacedBy(HuiSpace.s)
        ) {
            item {
                Column(modifier = Modifier.padding(bottom = HuiSpace.s)) {
                    ZakoText("设置", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Light, modifier = Modifier.semantics { heading() })
                    Spacer(Modifier.height(4.dp))
                    ZakoText(
                        "${AppIdentity.NAME} · ${BuildConfig.VERSION_NAME}",
                        color = Color.White.huiTertiary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // ── 配置与个性化 ────────────────────────────────────────────
            item { SectionLabel("配置与个性化") }
            item {
                SettingsRow(
                    icon = Icons.Default.AutoAwesome,
                    title = "恋雪核心 v2.0Plus",
                    subtitle = "内置核心、恢复模式与模块专属壁纸",
                    onClick = onNavigateToCore
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Palette,
                    title = "主题设置",
                    subtitle = "材质、壁纸、动画与主色",
                    onClick = onNavigateToTheme
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Language,
                    title = "语言设置",
                    subtitle = "简繁 / 英日韩俄 / 杂鱼模式",
                    onClick = onNavigateToLanguage
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Memory,
                    title = "内核模块",
                    subtitle = "查看模块校验、KMI 与当前内核兼容性",
                    onClick = onNavigateToKernelModules
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Bolt,
                    title = "动效实验室",
                    subtitle = "1128 种动效组合 · 实时预览",
                    onClick = onNavigateToEffects
                )
            }
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    ToggleRow(
                        icon = Icons.Default.CloudDownload,
                        title = "检查模块更新",
                        subtitle = "进入模块页时按仓库版本比对，标记可更新的模块",
                        checked = AppSettings.isCheckModuleUpdateEnabled,
                        accent = accent
                    ) { on ->
                        AppSettings.isCheckModuleUpdateEnabled = on
                        AppSettings.save()
                    }
                }
            }

            item {
                SettingsRow(icon = Icons.Default.SettingsBackupRestore, title = "外观备份与恢复",
                    subtitle = "离线保存主题参数与语言，确认后恢复；不包含授权或壁纸文件",
                    onClick = onNavigateToAppearanceBackup)
            }

            item {
                SettingsRow(icon = Icons.Default.SwapHoriz, title = "迁移与兼容",
                    subtitle = "检查现有 Root、授权接口与切换准备情况",
                    onClick = onNavigateToMigrationCheck)
            }

            // ── 引擎特性 ────────────────────────────────────────────────
            item { SectionLabel("HUI 独有特性", modifier = Modifier.padding(top = HuiSpace.m)) }
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(HuiSpace.m)) {
                        FeatureRow(Icons.Default.Hub, "引擎状态", "分别检测 HUI 模块与外部管理器的 Root")
                        FeatureRow(Icons.Default.Security, "刷入预检", "分区识别、兼容性检查与操作确认")
                        FeatureRow(Icons.Default.SettingsBackupRestore, "历史快照", "查看旧方舟清单，外观设置单独备份")
                        FeatureRow(Icons.Default.Language, "模块 WebUI", "读取模块静态页面并限制文件访问范围")
                    }
                }
            }

            // ── 安全与反作弊 ────────────────────────────────────────────
            item { SectionLabel("安全与反作弊", modifier = Modifier.padding(top = HuiSpace.m)) }
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        ToggleRow(
                            icon = Icons.Default.Security,
                            title = "作弊哨兵",
                            subtitle = "检测到高风险进程组合时提醒你；不会自动清理环境或修改 Root 授权",
                            checked = AppSettings.cheatSentinelEnabled,
                            accent = accent
                        ) { on ->
                            AppSettings.cheatSentinelEnabled = on
                            AppSettings.save()
                        }
                        if (AppSettings.cheatPurgeCount > 0) {
                            Spacer(Modifier.height(HuiSpace.s))
                            ZakoText(
                                "历史风险提示 ${AppSettings.cheatPurgeCount} 次 · " +
                                    EnvironmentPurge.remainingLockText(),
                                color = Color(0xFFFFC107),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            // ── 系统守护 ────────────────────────────────────────────────
            item { SectionLabel("系统守护", modifier = Modifier.padding(top = HuiSpace.m)) }
            item {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        // 这两个开关此前只写不读、也没有任何 UI ——
                        // SystemGuardian 里写着对应的守护逻辑，但用户永远开不了。
                        ToggleRow(
                            icon = Icons.Default.DeveloperMode,
                            title = "防开发者选项被重置",
                            subtitle = "定期把开发者选项开关改回来（30 秒一次）",
                            checked = AppSettings.isAntiDevOptionsEnabled,
                            accent = accent
                        ) { on ->
                            AppSettings.isAntiDevOptionsEnabled = on
                            AppSettings.save()
                        }
                        Spacer(Modifier.height(HuiSpace.m))
                        // 电池优化豁免：系统监控 / Root 审计都是前台服务，
                        // 被厂商的省电策略杀掉之后监控就静默中断了，而用户完全不知道。
                        SettingsRow(
                            icon = Icons.Default.BatteryFull,
                            title = "忽略电池优化",
                            subtitle = "防止系统在后台杀掉监控与守护进程",
                            embedded = true,
                            onClick = {
                                runCatching {
                                    val uri = android.net.Uri.parse("package:${context.packageName}")
                                    context.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                            uri
                                        )
                                    )
                                }.onFailure {
                                    Toast.makeText(context, "无法打开电池优化设置，请手动在系统设置里关闭", Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                        Spacer(Modifier.height(HuiSpace.m))
                        ToggleRow(
                            icon = Icons.Default.Shield,
                            title = "Root 掉线守护",
                            subtitle = "定期确认 Root，掉线或恢复时通知；不会自动恢复权限",
                            checked = AppSettings.isAntiRootLossEnabled,
                            accent = accent
                        ) { on ->
                            AppSettings.isAntiRootLossEnabled = on
                            AppSettings.save()
                        }
                    }
                }
            }

            // ── 外观恢复 ────────────────────────────────────────────────
            item { SectionLabel("外观恢复", modifier = Modifier.padding(top = HuiSpace.m)) }
            item {
                SettingsRow(
                    icon = Icons.Default.RestartAlt,
                    title = "恢复默认外观",
                    subtitle = "恢复 12 项外观与语言默认值，保留壁纸、授权和守护设置",
                    onClick = { if (!isResetting) showResetDialog = true }
                )
            }

            // ── Local, user-reviewed diagnostics ─────────────────────────
            item { SectionLabel("诊断", modifier = Modifier.padding(top = HuiSpace.m)) }
            item {
                SettingsRow(icon = Icons.Default.Description, title = "本地诊断报告",
                    subtitle = "无需 Root，预览脱敏内容后保存或分享", onClick = onNavigateToDiagnostics)
            }
            item {
                SettingsRow(icon = Icons.Default.BugReport, title = "崩溃日志",
                    subtitle = "有界读取本地记录，支持预览和确认清除", onClick = onNavigateToCrashLog)
            }

            // ── 关于 ────────────────────────────────────────────────────
            item { SectionLabel("关于", modifier = Modifier.padding(top = HuiSpace.m)) }
            item(key = "sponsor") {
                SettingsRow(
                    icon = Icons.Default.FavoriteBorder,
                    title = "赞助支持",
                    subtitle = "通过浏览器打开赞助页面，支持 Hypriv 持续开发",
                    onClick = {
                        runCatching {
                            uriHandler.openUri("https://huijui123neo.github.io/donate-site/")
                        }.onFailure {
                            Toast.makeText(
                                context,
                                zakoString("无法打开赞助页面，请检查是否安装浏览器"),
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                )
            }
            item {
                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onNavigateToAbout) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.hui_brand_image),
                            contentDescription = null,
                            modifier = Modifier.size(52.dp).clip(CircleShape)
                        )
                        Spacer(Modifier.width(HuiSpace.m))
                        Column(modifier = Modifier.weight(1f)) {
                            ZakoText(AppIdentity.NAME, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                            ZakoText(
                                "${BuildConfig.VERSION_NAME} · HUI",
                                color = Color.White.huiTertiary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Spacer(Modifier.width(HuiSpace.s))
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = Color.White.huiTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { if (!isResetting) showResetDialog = false },
            title = { ZakoText("恢复默认外观", color = Color.White) },
            text = {
                ZakoText(
                    "将恢复 12 项外观与语言默认值，包括核心页面的显示参数。当前壁纸文件与所选类型、授权记录、模块、守护设置和引导状态均会保留。是否继续？",
                    color = Color.White.huiSecondary
                )
            },
            confirmButton = {
                TextButton(enabled = !isResetting, onClick = restore@{
                    if (isResetting) return@restore
                    isResetting = true
                    scope.launch {
                        try {
                            AppearanceBackupStore.apply(context.applicationContext, AppearanceBackup())
                            currentCoroutineContext().ensureActive()
                            showResetDialog = false
                            Toast.makeText(context, "已恢复默认外观与语言，当前壁纸已保留。", Toast.LENGTH_SHORT).show()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            Toast.makeText(context, "外观恢复未完成：${failure.message ?: "请重试"}", Toast.LENGTH_LONG).show()
                        } finally { isResetting = false }
                    }
                }) {
                    ZakoText(if (isResetting) "正在恢复…" else "恢复默认外观", color = accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(enabled = !isResetting, onClick = { showResetDialog = false }) {
                    ZakoText("取消", color = Color.White.huiSecondary)
                }
            },
            containerColor = Color(0xFF1C1C21)
        )
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HuiIconBadge(icon = icon, tint = accent, size = 38.dp, iconSize = 19.dp)
        Spacer(Modifier.width(HuiSpace.m))
        Column(modifier = Modifier.weight(1f)) {
            ZakoText(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(HuiSpace.s))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.75f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.10f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.12f)
            )
        )
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    ZakoText(
        text,
        color = Color.White.huiTertiary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier.padding(start = 4.dp, bottom = 2.dp).semantics { heading() }
    )
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    danger: Boolean = false,
    embedded: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (danger) Color(0xFFEF4444) else AppSettings.accentColor.color

    val content: @Composable () -> Unit = {
        Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            HuiIconBadge(icon = icon, tint = tint, size = 38.dp, iconSize = 19.dp)
            Spacer(modifier = Modifier.width(HuiSpace.m))
            Column(modifier = Modifier.weight(1f)) {
                ZakoText(
                    title,
                    color = if (danger) Color(0xFFEF4444) else Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(2.dp))
                ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(HuiSpace.s))
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                tint = Color.White.huiTertiary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
    if (embedded) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 4.dp)
        ) { content() }
    } else {
        GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) { content() }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HuiIconBadge(icon = icon, tint = AppSettings.accentColor.color, size = 32.dp, iconSize = 16.dp, corner = 10.dp)
        Spacer(modifier = Modifier.width(HuiSpace.m))
        Column(modifier = Modifier.weight(1f)) {
            ZakoText(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(1.dp))
            ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}
