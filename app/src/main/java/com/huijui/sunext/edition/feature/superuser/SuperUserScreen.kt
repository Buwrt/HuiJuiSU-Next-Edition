package com.huijui.sunext.edition.feature.superuser

import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.root.RootApp
import com.huijui.sunext.edition.core.root.RootAppEntry
import com.huijui.sunext.edition.core.root.RootPolicyState
import com.huijui.sunext.edition.core.root.RootStatusRepository
import com.huijui.sunext.edition.core.root.forVerifiedRoot
import com.huijui.sunext.edition.core.root.SuperUserRepository
import com.huijui.sunext.edition.core.ui.design.HuiAlpha
import com.huijui.sunext.edition.core.ui.design.HuiEmpty
import com.huijui.sunext.edition.core.ui.design.HuiError
import com.huijui.sunext.edition.core.ui.design.HuiLoading
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings

/**
 * 超级用户（Root 授权）页 —— 从"演示壳子"重构成真页面。
 *
 * 重构前：
 *   - 列表是 `mockApps = listOf("com.termux", "com.android.shell", "com.example.hacker")`，
 *     三条硬编码，跟设备上装了什么无关，也不显示图标；
 *   - 开关调用的 `SuperUserManager.saveAllowlist()` 因为 `init()` 从未被调用，
 *     `appContext` 为 null，**整个写入是空操作**，退出重进全部归零；
 *   - 主页「授权 N」读的是 `AppSettings.grantedApps`，跟这一页存的又不是同一份数据。
 *
 * 现在：PackageManager 真实枚举 + 真图标（LruCache）+ 搜索 + 已授权筛选，
 * 授权集合只取自本次回读成功的 RootPolicyState.Confirmed，旧显示缓存不作为依据。
 */
@Composable
fun SuperUserScreen(onOpenKpInstall: () -> Unit = {}) {
    val context = LocalContext.current
    val compactHeader = LocalConfiguration.current.screenHeightDp < 600 ||
        WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val accent = AppSettings.accentColor.color
    val scope = rememberCoroutineScope()
    val observedPolicyState by SuperUserRepository.policyState.collectAsState()
    val rootStatus by RootStatusRepository.status.collectAsState()
    val rootHealth by RootStatusRepository.probeHealth.collectAsState()
    val policyState = observedPolicyState.forVerifiedRoot(rootStatus, rootHealth)
    val policyKnown = policyState is RootPolicyState.Confirmed
    val grantedSet = policyState.confirmedPackages
    val kpMode = com.huijui.sunext.edition.core.root.KernelPatchBackend.currentMode()

    var query by rememberSaveable { mutableStateOf("") }
    var onlyGranted by rememberSaveable { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<RootAppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    var modifyingPackage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey) {
        loading = true
        error = null
        try {
            RootStatusRepository.refresh(force = true)
            entries = SuperUserRepository.loadInstalledApps(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "读取应用列表失败"
        } finally { loading = false }
    }

    // 过滤 + 排序全部在本地算，不进 IO；toggle 时不需要重新扫包
    val filterGranted = onlyGranted && policyKnown
    val visible = remember(entries, grantedSet, query, filterGranted) {
        val q = query.trim()
        entries.asSequence()
            .filter { !filterGranted || grantedSet.contains(it.packageName) }
            .filter { q.isEmpty() || it.label.contains(q, true) || it.packageName.contains(q, true) }
            .map { it.toRootApp(grantedSet.contains(it.packageName)) }
            .sortedWith(
                compareBy<RootApp> { it.isSystem }
                    .thenBy { it.label.lowercase() }
            )
            .toList()
    }

    HuiFrostedScaffold(topBar = {
        // ── 头部 ────────────────────────────────────────────────────
        Column(modifier = Modifier.padding(horizontal = HuiSpace.screen)) {
            Spacer(Modifier.height((if (compactHeader) HuiSpace.s else HuiSpace.contentTop) + LocalHuiTopContentPadding.current))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText("超级用户", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Light)
                    Spacer(Modifier.height(2.dp))
                    ZakoText(
                        if (policyKnown) "SUPERUSER · 已确认授权 ${grantedSet.size}" else "SUPERUSER · 授权未核验",
                        color = Color.White.huiTertiary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (kpMode.isActive) {
                        ZakoText(
                            kpMode.publicLabel +
                                (if (kpMode == com.huijui.sunext.edition.core.root.KernelPatchMode.MANAGER)
                                    " · ${kpMode.short}" else ""),
                            color = if (kpMode == com.huijui.sunext.edition.core.root.KernelPatchMode.MANAGER)
                                accent else Color(0xFF00E5FF),
                            fontSize = 10.sp
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(accent.copy(alpha = 0.14f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Security, null, tint = accent, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(if (compactHeader) HuiSpace.s else HuiSpace.l))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    ZakoText("搜索应用名或包名", color = Color.White.copy(alpha = 0.32f), fontSize = 13.sp)
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(18.dp))
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Clear, "清除搜索", tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(18.dp))
                        }
                    }
                },
                textStyle = TextStyle(fontSize = 14.sp, color = Color.White),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent.copy(alpha = 0.55f),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.10f),
                    focusedContainerColor = Color.White.copy(alpha = 0.05f),
                    unfocusedContainerColor = Color.White.copy(alpha = 0.04f),
                    cursorColor = accent
                )
            )

            Spacer(Modifier.height(if (compactHeader) HuiSpace.s else HuiSpace.m))

            Row(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(HuiSpace.s)) {
                FilterChip(
                    text = "全部应用",
                    selected = !filterGranted,
                    accent = accent,
                    onClick = { onlyGranted = false }
                )
                FilterChip(
                    text = if (policyKnown) "已授权 ${grantedSet.size}" else "授权未核验",
                    selected = filterGranted,
                    enabled = policyKnown,
                    accent = accent,
                    onClick = { onlyGranted = true }
                )
            }

            Spacer(Modifier.height(if (compactHeader) HuiSpace.xs else HuiSpace.s))

            if (!compactHeader) {
                // 如实说明授权/撤销的实际语义，避免用户误以为拨一下开关就立刻生效/失效
                ZakoText(
                    policyState.detail,
                    color = Color.White.copy(alpha = 0.32f),
                    fontSize = 9.5.sp,
                    lineHeight = 13.sp
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !loading && modifyingPackage == null && policyState !is RootPolicyState.Loading, onClick = { reloadKey++ }) {
                        ZakoText(if (modifyingPackage != null) "正在核验修改…" else "重新核验授权", color = accent, fontSize = 12.sp)
                    }
                    // 授权未核验 / 内核拒绝写入时，直接把用户送到能解决问题的地方，
                    // 不用自己在首页找「修补 / 安装」入口。
                    if (!policyKnown) {
                        TextButton(onClick = onOpenKpInstall) {
                            ZakoText("去修补 / 安装", color = Color(0xFF00E5FF), fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(if (compactHeader) HuiSpace.xs else HuiSpace.s))
            }
        }

    }) { topInset ->
        // ── 列表 ────────────────────────────────────────────────────
        val err = error
        when {
            loading -> HuiLoading(modifier = Modifier.padding(top = topInset + 48.dp), text = "正在读取已安装应用")
            err != null -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = HuiSpace.screen),
                contentPadding = PaddingValues(top = topInset, bottom = HuiSpace.contentBottom + LocalHuiBottomContentPadding.current)
            ) {
                item { HuiError(message = err, onRetry = { reloadKey++ }) }
            }
            visible.isEmpty() -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = HuiSpace.screen),
                contentPadding = PaddingValues(top = topInset, bottom = HuiSpace.contentBottom + LocalHuiBottomContentPadding.current)
            ) {
                item {
                    HuiEmpty(
                        icon = Icons.Default.SearchOff,
                        title = when {
                            query.isNotBlank() -> "没有匹配的应用"
                            filterGranted -> "还没有已确认授权的应用"
                            else -> "没有可授权的应用"
                        },
                        subtitle = when {
                            query.isNotBlank() -> if (filterGranted) "没有已授权应用匹配该关键词，试试其他搜索词" else "换个关键词试试"
                            filterGranted -> "本次后端回读的名单为空；可在当前支持的后端中修改授权"
                            else -> "这台设备上没有读取到可授权的应用"
                        },
                        actionLabel = if (compactHeader) "重新核验授权" else null,
                        onAction = { reloadKey++ }
                    )
                }
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = HuiSpace.screen),
                contentPadding = PaddingValues(top = topInset, bottom = HuiSpace.contentBottom + LocalHuiBottomContentPadding.current),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (compactHeader) item(key = "hui:superuser-policy-notice") {
                    Column(verticalArrangement = Arrangement.spacedBy(HuiSpace.xs)) {
                        ZakoText(policyState.detail, color = Color.White.copy(alpha = 0.5f), fontSize = 9.5.sp, lineHeight = 13.sp)
                        TextButton(enabled = !loading && modifyingPackage == null && policyState !is RootPolicyState.Loading,
                            onClick = { reloadKey++ }) {
                            ZakoText(if (modifyingPackage != null) "正在核验修改…" else "重新核验授权", color = accent, fontSize = 12.sp)
                        }
                    }
                }
                items(items = visible, key = { it.packageName }) { app ->
                    AppRow(
                        app = app,
                        accent = accent,
                        policyKnown = policyKnown,
                        enabled = !loading && modifyingPackage == null,
                        isBusy = modifyingPackage == app.packageName,
                        onToggle = { granted ->
                            // Set the guard before launching so rapid taps never queue duplicate writes.
                            if (modifyingPackage == null && policyKnown && !loading) {
                                modifyingPackage = app.packageName
                                scope.launch {
                                    try {
                                        val ok = SuperUserRepository.setGranted(context, app.packageName, granted)
                                        if (!ok) {
                                            Toast.makeText(context, SuperUserRepository.lastError.ifBlank {
                                                if (granted) "底层拒绝授权：${app.label}" else "撤销失败：${app.label}"
                                            }, Toast.LENGTH_SHORT).show()
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "授权操作未能完整核验，请重新核验后确认结果", Toast.LENGTH_SHORT).show()
                                    } finally {
                                        modifyingPackage = null
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterChip(text: String, selected: Boolean, accent: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f))
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        ZakoText(
            text,
            color = if (selected) accent else Color.White.huiSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
private fun AppRow(app: RootApp, accent: Color, policyKnown: Boolean, enabled: Boolean, isBusy: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(packageName = app.packageName, size = 38.dp)

        Spacer(Modifier.width(HuiSpace.m))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZakoText(
                    app.label,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (app.isSystem) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        ZakoText("系统", color = Color.White.huiTertiary, fontSize = 9.sp)
                    }
                }
            }
            Spacer(Modifier.height(1.dp))
            ZakoText(
                app.packageName,
                color = Color.White.copy(alpha = 0.30f),
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(HuiSpace.s))

        if (isBusy || !policyKnown) {
            ZakoText(if (isBusy) "核验中" else "未核验", color = Color.White.huiTertiary, fontSize = 10.sp)
            Spacer(Modifier.width(4.dp))
        }
        Switch(
            enabled = policyKnown && enabled,
            checked = app.granted,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.75f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.10f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.12f)
            )
        )
    }
}

@Composable
private fun AppIcon(packageName: String, size: Dp) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sizePx = with(density) { size.roundToPx() }

    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName, sizePx) {
        value = SuperUserRepository.loadIcon(context, packageName, sizePx)
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(11.dp))
            .background(Color.White.copy(alpha = HuiAlpha.HAIRLINE)),
        contentAlignment = Alignment.Center
    ) {
        bitmap?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                modifier = Modifier.size(size)
            )
        }
    }
}
