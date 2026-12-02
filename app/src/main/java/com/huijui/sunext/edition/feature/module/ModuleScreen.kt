package com.huijui.sunext.edition.feature.module

import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material3.TextButton
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import com.huijui.sunext.edition.core.ui.component.HuiLazyColumn as LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.huijui.sunext.edition.core.root.*
import com.huijui.sunext.edition.core.ui.effect.HuiSkeletonList
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.design.HuiError
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ModuleTab { LOCAL, ONLINE }

@Composable
fun ModuleScreen(onNavigateToWebUI: (name: String, path: String) -> Unit, onOpenBuiltinCore: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val compactHeader = LocalConfiguration.current.screenHeightDp < 600 ||
        WindowInsets.ime.getBottom(LocalDensity.current) > 0

    var currentTab by rememberSaveable { mutableStateOf(ModuleTab.LOCAL) }
    val rootStatus by RootStatusRepository.status.collectAsState()
    var moduleProvider by remember { mutableStateOf<RootManager?>(null) }
    val rootHealth by RootStatusRepository.probeHealth.collectAsState()
    val currentManager = (rootStatus as? HuiRootStatus.Working)?.manager
    val canManage = rootHealth.isVerified && currentManager == moduleProvider &&
        moduleProvider?.let { ModuleManagementPolicy.canManage(it) } == true
    LaunchedEffect(Unit) { RootStatusRepository.refresh() }

    // Local state
    var installedModules by remember { mutableStateOf<List<InstalledModule>>(emptyList()) }
    var isLoadingLocal by remember { mutableStateOf(true) }
    var localError by remember { mutableStateOf<String?>(null) }
    var localLoadGeneration by remember { mutableStateOf(0) }
    var updateCheckJob by remember { mutableStateOf<Job?>(null) }
    var busyModuleId by remember { mutableStateOf<String?>(null) }
    var operationMessage by remember { mutableStateOf<String?>(null) }
    var operationSucceeded by remember { mutableStateOf(false) }
    
    // Online state
    var remoteModules by remember { mutableStateOf<List<ModuleRepoProvider.RemoteModule>>(emptyList()) }
    var isLoadingRemote by remember { mutableStateOf(false) }
    var remoteError by remember { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    
    var pendingUninstall by remember { mutableStateOf<InstalledModule?>(null) }

    val visibleLocal = installedModules.filter { searchQuery.isBlank() || (it.name + it.id + it.author + it.description).contains(searchQuery.trim(), true) }

    // Detail state
    var selectedModuleDetail by remember { mutableStateOf<ModuleRepoProvider.RemoteModule?>(null) }

    // 待安装的 ZIP：交给 ModuleInstallDialog 处理（它自带流式进度与失败原因）
    var installRequest by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    // 点击模块卡后打开的详情
    var detailModule by remember { mutableStateOf<InstalledModule?>(null) }

    suspend fun loadLocalModules() {
        val generation = ++localLoadGeneration
        updateCheckJob?.cancel()
        isLoadingLocal = true
        localError = null
        try {
            val inventory = withContext(Dispatchers.IO) { ModuleManager.readModules() }
            if (generation != localLoadGeneration) return
            moduleProvider = inventory.manager
            val result = inventory.modules
            // Local modules are immediately usable, even while the online repository is unavailable.
            installedModules = result
            if (AppSettings.isCheckModuleUpdateEnabled && result.isNotEmpty()) {
                updateCheckJob = scope.launch {
                    try {
                        val remote = withContext(Dispatchers.IO) { ModuleRepoProvider.fetchModules().associateBy { it.id } }
                        if (generation == localLoadGeneration) {
                            installedModules = result.map { installed ->
                                installed.copy(updateAvailable = remote[installed.id]?.version?.let { it != installed.version } == true)
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Online checks do not invalidate a confirmed local list. */ }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (generation == localLoadGeneration) {
                installedModules = emptyList()
                moduleProvider = null
                localError = failure.message ?: "模块列表读取失败，请确认 Root 授权后重试"
            }
        } finally {
            if (generation == localLoadGeneration) isLoadingLocal = false
        }
    }

    suspend fun changeModule(module: InstalledModule, action: ModuleAction) {
        if (busyModuleId != null || !canManage || isLoadingLocal) return
        busyModuleId = module.id
        operationMessage = null
        try {
            val result = ModuleManager.manageModule(module.id, action, module.sourceManager)
            operationSucceeded = result.success
            operationMessage = result.message
            loadLocalModules()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            operationSucceeded = false
            operationMessage = "操作结果未能确认，请刷新模块列表或在原管理器检查后再操作"
            loadLocalModules()
        } finally {
            busyModuleId = null
        }
    }

    suspend fun fetchRemoteModules() {
        if (isLoadingRemote) return
        isLoadingRemote = true; remoteError = null
        try {
            val list = withContext(Dispatchers.IO) { ModuleRepoProvider.fetchModules() }
            if (list.isEmpty()) remoteError = "仓库里空空如也" else remoteModules = list.sortedByDescending { it.downloadCount }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { remoteError = "读取仓库失败：${e.message ?: "请检查网络后重试"}" } finally { isLoadingRemote = false }
    }

    LaunchedEffect(currentTab, rootStatus) {
        if (currentTab == ModuleTab.LOCAL) loadLocalModules()
    }

    // Root observations do not cancel a separate online repository request.
    LaunchedEffect(currentTab) {
        if (currentTab == ModuleTab.ONLINE && remoteModules.isEmpty()) {
            scope.launch { fetchRemoteModules() }
        }
    }

    // 🚀 文件选择器（纯血安装 ZIP）
    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        // ⚠️ 旧实现在这里调用了 ModuleManager.installModule() —— 那是个**恒返回 false** 的占位桩，
        //    于是每次导入都失败，还弹「请通过专属弹窗安装」，而那个 ModuleInstallDialog
        //    全项目从来没有被渲染过一次。整条 ZIP 安装链路是断的。
        //    现在直接把 Uri 交给真正的安装对话框。
        uri?.let { u ->
            val name = u.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "module.zip"
            installRequest = name to u
        }
    }

    // ── 模块详情弹窗 ──
    detailModule?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { detailModule = null },
            title = { ZakoText(m.name, color = Color.White, fontSize = 16.sp) },
            text = {
                Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZakoText("版本  v${m.version}", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    ZakoText("作者  ${m.author}", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                    ZakoText("ID    ${m.id}", color = Color.White.copy(alpha = 0.35f), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    if (m.description.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        ZakoText(m.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    ZakoText(
                        when {
                            m.removePending -> "状态：等待卸载（重启后生效）"
                            m.isEnabled -> "状态：已启用"
                            else -> "状态：已停用"
                        },
                        color = if (m.isEnabled) Color(0xFF81C784) else Color(0xFFFFC107),
                        fontSize = 12.sp
                    )
                    if (m.updateAvailable) {
                        ZakoText("有新版本可以更新", color = Color(0xFF00E5FF), fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = canManage && !isLoadingLocal && busyModuleId == null && !m.removePending, onClick = {
                    detailModule = null
                    scope.launch {
                        changeModule(m, if (m.isEnabled) ModuleAction.DISABLE else ModuleAction.ENABLE)
                    }
                }) {
                    ZakoText(if (m.isEnabled) "停用" else "启用", color = AppSettings.accentColor.color, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                Row {
                    m.webUiPath?.let { path ->
                        TextButton(onClick = { detailModule = null; onNavigateToWebUI(m.name, path) }) {
                            ZakoText("WebUI", color = AppSettings.accentColor.color)
                        }
                    }
                    TextButton(enabled = canManage && !isLoadingLocal && busyModuleId == null && !m.removePending, onClick = {
                        detailModule = null
                        pendingUninstall = m
                    }) {
                        ZakoText("卸载", color = if (canManage) Color(0xFFEF4444) else Color.White.copy(alpha = 0.3f))
                    }
                    TextButton(onClick = { detailModule = null }) {
                        ZakoText("关闭", color = Color.White.copy(alpha = 0.6f))
                    }
                }
            },
            containerColor = Color(0xFF1C1C21)
        )
    }

    pendingUninstall?.let { module ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("卸载模块") },
            text = { Text("将标记「" + module.name + "」为待卸载，重启后生效。") },
            confirmButton = { TextButton(enabled = canManage && !isLoadingLocal && busyModuleId == null, onClick = {
                pendingUninstall = null
                scope.launch {
                    changeModule(module, ModuleAction.UNINSTALL)
                }
            }) { Text("确认卸载") } },
            dismissButton = { TextButton(onClick = { pendingUninstall = null }) { Text("取消") } }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 真正的安装入口
        installRequest?.let { (name, u) ->
            Dialog(onDismissRequest = {}, properties = DialogProperties(
                usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false
            )) {
                ModuleInstallDialog(
                    fileName = name,
                    zipUri = u,
                    onDismiss = {
                        installRequest = null
                        scope.launch { loadLocalModules() }
                    }
                )
            }
        }

        HuiFrostedScaffold(topBar = {
          Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Spacer(modifier = Modifier.height((if (compactHeader) 8.dp else 24.dp) + LocalHuiTopContentPadding.current))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZakoText("模块拓展", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Light, modifier = Modifier.weight(1f))
                
                // 🛡️ 只有纯血 HUI 才显示导入按钮
                if (currentTab == ModuleTab.LOCAL && canManage) {
                    IconButton(enabled = !isLoadingLocal && busyModuleId == null, onClick = { zipPickerLauncher.launch("application/zip") }) {
                        Icon(Icons.Default.Add, "导入模块", tint = Color.White)
                    }
                }
                
                IconButton(enabled = if (currentTab == ModuleTab.LOCAL) !isLoadingLocal && busyModuleId == null else !isLoadingRemote, onClick = { scope.launch { if (currentTab == ModuleTab.LOCAL) loadLocalModules() else { remoteModules = emptyList(); fetchRemoteModules() } } }) {
                    Icon(Icons.Default.Refresh, "刷新模块列表", tint = Color.White)
                }
            }
            Spacer(modifier = Modifier.height(if (compactHeader) 8.dp else 12.dp))

            if (!compactHeader) {
                GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onOpenBuiltinCore) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).background(AppSettings.accentColor.color.copy(alpha = 0.14f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.AutoAwesome, null, tint = AppSettings.accentColor.color, modifier = Modifier.size(21.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            ZakoText("恋雪核心 · v2.0Plus", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            ZakoText("内置 · 核心设置与专属壁纸", color = Color.White.copy(alpha = 0.5f), fontSize = 11.sp)
                        }
                        Icon(Icons.Default.ChevronRight, "打开内置核心", tint = AppSettings.accentColor.color, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Tab
            Row(modifier = Modifier.fillMaxWidth().selectableGroup().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(0.06f)).padding(4.dp)) {
                listOf(ModuleTab.LOCAL to "本地已装", ModuleTab.ONLINE to "在线仓库").forEach { (tab, label) ->
                    val selected = currentTab == tab
                    val bgColor = if (selected) AppSettings.accentColor.color.copy(alpha = 0.3f) else Color.Transparent
                    Box(modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bgColor).selectable(selected = selected, role = Role.Tab, onClick = { currentTab = tab }).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        ZakoText(label, color = if (selected) AppSettings.accentColor.color else Color.White.copy(0.5f), fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Spacer(modifier = Modifier.height(if (compactHeader) 8.dp else 16.dp))

                    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(0.08f)).padding(horizontal = 16.dp, vertical = if (compactHeader) 8.dp else 12.dp)) {
                        Row(modifier = Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Search, null, tint = Color.White.copy(0.5f), modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            BasicTextField(
                                value = searchQuery,
                                singleLine = true,
                                onValueChange = { searchQuery = it },
                                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                                cursorBrush = SolidColor(AppSettings.accentColor.color),
                                modifier = Modifier.weight(1f),
                                decorationBox = { innerTextField ->
                                    if (searchQuery.isEmpty()) ZakoText("搜索名称、ID 或作者", color = Color.White.copy(0.3f), fontSize = 14.sp)
                                    innerTextField()
                                }
                            )
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Clear, "清除搜索", tint = Color.White.copy(0.5f), modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(if (compactHeader) 8.dp else 16.dp))

            if (currentTab == ModuleTab.LOCAL && !compactHeader) {
                if (!isLoadingLocal && localError == null && !canManage) {
                    ZakoText(
                        if (!rootHealth.isVerified) rootHealth.detail else "当前后端的模块管理协议未确认，仅可查看。",
                        color = Color(0xFFFFC107), fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                    )
                }
                operationMessage?.let { message ->
                    ZakoText(message, color = if (operationSucceeded) Color(0xFF81C784) else Color(0xFFFFC107),
                        fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
                }
            }
          }
        }) { topInset ->
          Box(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            if (currentTab == ModuleTab.LOCAL) {
                if (isLoadingLocal) {
                    HuiSkeletonList(modifier = Modifier.fillMaxSize().padding(top = topInset + 8.dp))
                } else if (localError != null) {
                    LazyColumn(Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = topInset, bottom = 20.dp + LocalHuiBottomContentPadding.current)) {
                        item { HuiError(message = localError!!, onRetry = { scope.launch { loadLocalModules() } }) }
                    }
                } else if (installedModules.isEmpty()) {
                    LazyColumn(Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = topInset, bottom = 20.dp + LocalHuiBottomContentPadding.current)) {
                        item { ZakoText(if (canManage) "尚未安装模块，可从右上角导入 ZIP。" else "当前后端未读取到已安装模块。",
                            color = Color.White.copy(alpha = 0.55f), fontSize = 14.sp) }
                        if (compactHeader) operationMessage?.let { message -> item {
                            ZakoText(message, color = if (operationSucceeded) Color(0xFF81C784) else Color(0xFFFFC107), fontSize = 12.sp)
                        } }
                    }
                } else if (visibleLocal.isEmpty()) {
                    LazyColumn(Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = topInset, bottom = 20.dp + LocalHuiBottomContentPadding.current)) {
                        item { ZakoText("没有找到匹配的模块", color = Color.White.copy(alpha = 0.55f)) }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(top = topInset + 6.dp, bottom = 20.dp + LocalHuiBottomContentPadding.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (compactHeader) {
                            if (!canManage) item(key = "hui:module-policy-notice") {
                                ZakoText(if (!rootHealth.isVerified) rootHealth.detail else "当前后端的模块管理协议未确认，仅可查看。",
                                    color = Color(0xFFFFC107), fontSize = 12.sp)
                            }
                            operationMessage?.let { message -> item(key = "hui:module-operation-result") {
                                ZakoText(message, color = if (operationSucceeded) Color(0xFF81C784) else Color(0xFFFFC107), fontSize = 12.sp)
                            } }
                        }
                        items(visibleLocal, key = { it.id }) { module ->
                            LocalModuleCard(module,
                                canManage = canManage && busyModuleId == null,
                                isBusy = busyModuleId == module.id,
                                onOpen = { detailModule = module },
                                onToggle = { enable -> 
                                    scope.launch { 
                                        changeModule(module, if (enable) ModuleAction.ENABLE else ModuleAction.DISABLE)
                                    } 
                                },
                                onUninstall = { pendingUninstall = module }
                            )
                        }
                    }
                }
            } else {
                // 在线仓库
                if (isLoadingRemote) {
                    HuiSkeletonList(modifier = Modifier.fillMaxSize().padding(top = topInset + 8.dp), rows = 5)
                } else if (remoteError != null) {
                    LazyColumn(Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = topInset, bottom = 20.dp + LocalHuiBottomContentPadding.current)) {
                        item { HuiError(message = remoteError!!, onRetry = { scope.launch { fetchRemoteModules() } }) }
                    }
                } else {
                    val trimmedQuery = searchQuery.trim()
                    val filteredList = remoteModules.filter { it.name.contains(trimmedQuery, true) || it.id.contains(trimmedQuery, true) || it.author.contains(trimmedQuery, true) }
                    if (filteredList.isEmpty()) {
                        LazyColumn(Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = topInset, bottom = 20.dp + LocalHuiBottomContentPadding.current)) {
                            item { ZakoText("没有找到匹配的模块", color = Color.White.copy(0.5f)) }
                        }
                    } else {
                        LazyColumn(contentPadding = PaddingValues(top = topInset + 6.dp, bottom = 20.dp + LocalHuiBottomContentPadding.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(filteredList, key = { it.id }) { m ->
                                Box(modifier = Modifier.clickable { selectedModuleDetail = m }) {
                                    RemoteModuleCard(module = m)
                                }
                            }
                        }
                    }
                }
            }
          }
        }
    }

    selectedModuleDetail?.let { module ->
        ModuleDetailDialog(module = module, onDismiss = { selectedModuleDetail = null })
    }
}

@Composable
fun ModuleDetailDialog(module: ModuleRepoProvider.RemoteModule, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        GlassCard(modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp)) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZakoText(module.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Clear, "关闭详情", tint = Color.White.copy(alpha = 0.7f)) }
                }
                Spacer(modifier = Modifier.height(4.dp))
                ZakoText("作者: ${module.author} | 下载量: ${module.downloadCount}", color = Color.White.copy(0.6f), fontSize = 12.sp)
                Spacer(modifier = Modifier.height(16.dp))
                ZakoText("介绍", color = AppSettings.accentColor.color, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                ZakoText(module.description.ifBlank { "无描述" }, color = Color.White.copy(0.8f), fontSize = 13.sp, modifier = Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()))
                Spacer(modifier = Modifier.height(16.dp))
                ZakoText("历史版本", color = AppSettings.accentColor.color, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(module.releases) { rel ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            ZakoText(rel.version, color = Color.White, fontSize = 13.sp)
                            ZakoText("${rel.size / 1024 / 1024} MB", color = Color.White.copy(0.5f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalModuleCard(module: InstalledModule, canManage: Boolean, isBusy: Boolean, onToggle: (Boolean) -> Unit, onUninstall: () -> Unit,
    onOpen: () -> Unit) {
    // 整张卡可点击 -> 打开详情弹窗（之前只有开关和卸载按钮能点，卡片本身没反应）
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onOpen) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 模块图标改成中性灰，避免每个页面都是蓝紫色调、彼此抢焦点
                Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Extension, null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(20.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText(module.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZakoText("v${module.version} · ${module.author}", color = Color.White.copy(0.5f), fontSize = 11.sp)
                        if (module.updateAvailable) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFF00E5FF).copy(alpha = 0.18f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) {
                                ZakoText("可更新", color = Color(0xFF00E5FF), fontSize = 9.sp)
                            }
                        }
                    }
                }
                if (isBusy) CircularProgressIndicator(modifier = Modifier.size(18.dp).padding(end = 4.dp), strokeWidth = 2.dp)
                Switch(checked = module.isEnabled, enabled = canManage && !module.removePending, onCheckedChange = onToggle, colors = SwitchDefaults.colors(checkedTrackColor = AppSettings.accentColor.color))
            }
            Spacer(modifier = Modifier.height(8.dp))
            ZakoText(module.description, color = Color.White.copy(0.7f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (module.removePending) ZakoText("等待卸载", color = Color(0xFFEF4444), fontSize = 11.sp, modifier = Modifier.padding(end = 12.dp))
                Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFEF4444).copy(alpha = 0.15f)).clickable(enabled = canManage && !module.removePending) { onUninstall() }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    ZakoText("卸载", color = Color(0xFFEF4444), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun RemoteModuleCard(module: ModuleRepoProvider.RemoteModule) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0EA5B7).copy(0.2f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.CloudDownload, null, tint = Color(0xFF0EA5B7), modifier = Modifier.size(24.dp))
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    ZakoText(module.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ZakoText("v${module.version} · ${module.downloadCount} 次下载", color = Color.White.copy(0.5f), fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            ZakoText(module.description ?: "无描述", color = Color.White.copy(0.7f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
