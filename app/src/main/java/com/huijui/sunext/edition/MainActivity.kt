package com.huijui.sunext.edition

import com.huijui.sunext.edition.feature.core.BuiltinCoreScreen
import com.huijui.sunext.edition.feature.hide.HideScreen
import com.huijui.sunext.edition.feature.settings.AboutScreen
import com.huijui.sunext.edition.feature.settings.DiagnosticsScreen
import com.huijui.sunext.edition.feature.settings.AppearanceBackupScreen
import com.huijui.sunext.edition.feature.settings.MigrationCheckScreen
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import com.huijui.sunext.edition.core.ui.language.zakoString

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.compose.setContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.LocalHuiTopContentPadding
import com.huijui.sunext.edition.core.ui.component.LocalHuiBottomContentPadding
import com.huijui.sunext.edition.core.ui.component.rememberHuiBackdropState
import com.huijui.sunext.edition.core.ui.component.huiBackdrop
import com.huijui.sunext.edition.core.ui.component.huiBackdropSource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import com.huijui.sunext.edition.core.ui.effect.HuiMotion
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.huijui.sunext.edition.core.root.RootStatusRepository
import com.huijui.sunext.edition.core.ui.component.LocalStrongGlass
import com.huijui.sunext.edition.core.ui.component.SmartBackground
import com.huijui.sunext.edition.core.ui.language.HuiStrings
import com.huijui.sunext.edition.core.ui.language.LanguageMode
import com.huijui.sunext.edition.core.ui.language.LocalLanguageMode
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.ui.theme.HuijuiTheme
import com.huijui.sunext.edition.core.utils.AppSettings
import com.huijui.sunext.edition.feature.install.KernelPatchInstallScreen
import com.huijui.sunext.edition.feature.kpm.KpmScreen
import com.huijui.sunext.edition.feature.module.ModuleScreen
import com.huijui.sunext.edition.feature.module.ModuleWebUIScreen
import com.huijui.sunext.edition.feature.onboarding.OnboardingScreen
import com.huijui.sunext.edition.feature.settings.LanguageSettingsScreen
import com.huijui.sunext.edition.feature.settings.SettingsScreen
import com.huijui.sunext.edition.feature.settings.ThemeSettingsScreen
import com.huijui.sunext.edition.feature.superuser.SuperUserScreen
import com.huijui.sunext.edition.feature.toolbox.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NavItem(val route: String, val title: String, val icon: ImageVector)

/** Keep enlarged navigation labels inside the bar and reserve the same space for content. */
@Composable
private fun bottomNavigationHeight() = with(LocalDensity.current) {
    maxOf(74.dp, 48.dp + 14.sp.toDp())
}

class MainActivity : ComponentActivity() {
    override fun onStop() {
        try { AppSettings.flushPending() }
        finally { super.onStop() }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            runCatching {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须在 super.onCreate 之前：SplashScreen 要在窗口创建前接管启动图，
        // 并在首帧后把主题切回 postSplashScreenTheme（否则会一直停在启动主题上）
        installSplashScreen()

        super.onCreate(savedInstanceState)
        com.huijui.sunext.edition.core.utils.HighRefreshRateHelper.enableMaxRefreshRate(this)
        AppSettings.init(this)
        // 崩溃捕获：此前 CrashHandler 全项目零引用，等于一次都没装上，
        // 线上崩了不会有任何本地日志可查。
        com.huijui.sunext.edition.core.utils.CrashHandler.init(this)

        // 通知权限：Manifest 里声明了 POST_NOTIFICATIONS，但全项目**从来没有申请过**。
        // Android 13+ 上没这个权限，系统监控 / Root 审计那两个前台服务的通知不会显示，
        // 用户看不到、也点不到「停止」，某些 OEM 还会因为"无通知的前台服务"直接杀进程。
        requestNotificationPermissionIfNeeded()

        // 跟随系统的「移除动画」：动画缩放为 0 时关掉我们所有动效
        runCatching {
            val scale = android.provider.Settings.Global.getFloat(
                contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            com.huijui.sunext.edition.core.ui.effect.HuiMotion.systemDisablesAnimations = scale == 0f
        }
        setContent {
            HuijuiTheme {
                MainApp()
            }
        }
    }
}

@Composable
fun MainApp() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val scope = rememberCoroutineScope()
    val chromeBackdrop = rememberHuiBackdropState()
    val startRoute = remember { if (AppSettings.onboardingCompleted) AppRoutes.HOME else AppRoutes.ONBOARDING }
    // Outgoing destinations remain composed during animated transitions. Bind every
    // action to its source entry so a second tap cannot navigate or pop a new page.
    fun canNavigate(source: NavBackStackEntry?): Boolean =
        source != null && navController.currentBackStackEntry == source &&
            source.lifecycle.currentState == Lifecycle.State.RESUMED

    fun openRoute(source: NavBackStackEntry, route: String) {
        if (canNavigate(source)) navController.navigate(route) { launchSingleTop = true }
    }

    fun goBack(source: NavBackStackEntry) {
        if (canNavigate(source) && navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    // 系统守护：只在用户真的开了对应开关时才跑，关掉就停，
    // 避免一个空转的 10 秒轮询白白耗电。
    DisposableEffect(AppSettings.isAntiDevOptionsEnabled, AppSettings.isAntiRootLossEnabled) {
        val wanted = AppSettings.isAntiDevOptionsEnabled || AppSettings.isAntiRootLossEnabled
        if (wanted) {
            com.huijui.sunext.edition.core.utils.SystemGuardian.startGuardian(scope)
        }
        onDispose { com.huijui.sunext.edition.core.utils.SystemGuardian.stopGuardian() }
    }

    // 生命期感知：切回前台强制重新探测一次（走统一状态源，不再各自起 su）
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch(Dispatchers.IO) {
                    RootStatusRepository.refresh(force = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hideBottomBar = currentRoute !in AppRoutes.topLevel
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showBottomBar = !hideBottomBar && !keyboardVisible
    val topContentInset = if (hideBottomBar) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val forceStrongGlass = hideBottomBar && currentRoute != AppRoutes.ONBOARDING
    val ownsBackground = currentRoute in setOf(AppRoutes.HUI_CORE, AppRoutes.MODULE_WEBUI)

    val languageMode = remember(AppSettings.currentLanguage) {
        HuiStrings.modeOf(AppSettings.currentLanguage)
    }

    CompositionLocalProvider(
        LocalLanguageMode provides languageMode,
        LocalStrongGlass provides forceStrongGlass,
        LocalHuiTopContentPadding provides topContentInset,
        LocalHuiBottomContentPadding provides if (showBottomBar) bottomNavigationHeight() + 36.dp else 0.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(
                if (hideBottomBar) Modifier else Modifier.huiBackdropSource(chromeBackdrop)
            )) {
            if (currentRoute != AppRoutes.ONBOARDING && !ownsBackground) {
                SmartBackground()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = (AppSettings.wallpaperDimAlpha * 1.2f).coerceIn(0f, 1f)))
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (currentRoute == AppRoutes.ONBOARDING || !hideBottomBar) Modifier else Modifier.statusBarsPadding())
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .imePadding()
            ) {
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        fadeIn(tween(HuiMotion.duration(220))) + scaleIn(initialScale = 0.986f, animationSpec = tween(HuiMotion.duration(220)))
                    },
                    exitTransition = { fadeOut(tween(HuiMotion.duration(150))) },
                    popEnterTransition = { fadeIn(tween(HuiMotion.duration(200))) },
                    popExitTransition = { fadeOut(tween(HuiMotion.duration(140))) }
                ) {
                    composable(AppRoutes.ONBOARDING) { entry ->
                        OnboardingScreen(onFinish = {
                            if (canNavigate(entry)) {
                                AppSettings.onboardingCompleted = true
                                AppSettings.save()
                                navController.navigate(AppRoutes.HOME) {
                                    popUpTo(AppRoutes.ONBOARDING) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        })
                    }
                    composable(AppRoutes.HOME) { entry ->
                        ToolboxScreen(
                            onNavigateToFlash = { openRoute(entry, AppRoutes.FLASH) },
                            onNavigateToOverride = { openRoute(entry, AppRoutes.CORE_OVERRIDE) },
                            onNavigateToModule = { openRoute(entry, AppRoutes.MODULES) },
                            onNavigateToHotInstall = { openRoute(entry, AppRoutes.HUI_MODE) },
                            onNavigateToRootCheck = { openRoute(entry, AppRoutes.MIGRATION_CHECK) },
                            onNavigateToKpInstall = { openRoute(entry, AppRoutes.KP_INSTALL) },
                            onNavigateToKpm = { openRoute(entry, AppRoutes.KPM) },
                            onNavigateToHiding = { openRoute(entry, AppRoutes.HIDING) },
                            onNavigateToSuperuser = { openRoute(entry, AppRoutes.SUPERUSER) },
                            onNavigateToAppearanceBackup = { openRoute(entry, AppRoutes.APPEARANCE_BACKUP) },
                            onNavigateToDiagnostics = { openRoute(entry, AppRoutes.DIAGNOSTICS) },
                            onNavigateToPerformance = { openRoute(entry, AppRoutes.CPU) }
                        )
                    }
                    composable(AppRoutes.HUI_MODE) { entry ->
                        HuiModeScreen(
                            onBack = { goBack(entry) },
                            onOpenKernelModules = { openRoute(entry, AppRoutes.KERNEL_MODULES) },
                            onOpenConsole = { openRoute(entry, AppRoutes.CONSOLE) }
                        )
                    }
                    composable(AppRoutes.HUI_CORE) { entry -> BuiltinCoreScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.CORE_OVERRIDE) { entry -> CoreOverrideScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.KERNEL_MODULES) { entry -> KernelModulesScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.EFFECTS) { entry -> EffectsGalleryScreen(onBack = { goBack(entry) }) }

                    composable(AppRoutes.FLASH) { entry -> FlashScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.KP_INSTALL) { entry ->
                        KernelPatchInstallScreen(
                            onBack = { goBack(entry) },
                            onOpenFlash = { openRoute(entry, AppRoutes.FLASH) },
                            onOpenKpm = { openRoute(entry, AppRoutes.KPM) }
                        )
                    }
                    composable(AppRoutes.KPM) { entry ->
                        KpmScreen(
                            onBack = { goBack(entry) },
                            onOpenKpInstall = { openRoute(entry, AppRoutes.KP_INSTALL) }
                        )
                    }
                    composable(AppRoutes.CONSOLE) { entry -> HuijuiConsoleScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.BACKUP) { entry -> BackupScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.CPU) { entry -> CpuControlScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.TWEAKS) { entry -> SystemTweaksScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.AUDIT) { entry -> RootAuditScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.APPS) { entry -> AppManagerScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.HARDWARE) { entry -> HardwareInfoScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.SENSORS) { entry -> SensorTestScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.SCREEN_TEST) { entry -> ScreenTestScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.QUICK_ACTION) { entry -> QuickActionScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.PERMISSIONS) { entry -> PermissionAuditScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.ARK) { entry ->
                        ArkScreen(onBack = { goBack(entry) },
                            onAppearanceBackup = { openRoute(entry, AppRoutes.APPEARANCE_BACKUP) })
                    }
                    composable(AppRoutes.HIDING) { entry -> HideScreen(onBack = { goBack(entry) }) }

                    composable(AppRoutes.TOOLS) { entry ->
                        ToolScreen(
                            onNavigateToConsole = { openRoute(entry, AppRoutes.CONSOLE) },
                            onNavigateToBackup = { openRoute(entry, AppRoutes.BACKUP) },
                            onNavigateToCpu = { openRoute(entry, AppRoutes.CPU) },
                            onNavigateToTweaks = { openRoute(entry, AppRoutes.TWEAKS) },
                            onNavigateToAudit = { openRoute(entry, AppRoutes.AUDIT) },
                            onNavigateToApps = { openRoute(entry, AppRoutes.APPS) },
                            onNavigateToHardware = { openRoute(entry, AppRoutes.HARDWARE) },
                            onNavigateToSensors = { openRoute(entry, AppRoutes.SENSORS) },
                            onNavigateToScreenTest = { openRoute(entry, AppRoutes.SCREEN_TEST) },
                            onNavigateToQuickAction = { openRoute(entry, AppRoutes.QUICK_ACTION) },
                            onNavigateToPermissions = { openRoute(entry, AppRoutes.PERMISSIONS) },
                            onNavigateToArk = { openRoute(entry, AppRoutes.ARK) },
                            onNavigateToHiding = { openRoute(entry, AppRoutes.HIDING) },
                            onNavigateToKernelModules = { openRoute(entry, AppRoutes.KERNEL_MODULES) },
                            onNavigateToHui = { openRoute(entry, AppRoutes.HUI_MODE) },
                            onNavigateToCore = { openRoute(entry, AppRoutes.HUI_CORE) }
                        )
                    }
                    composable(AppRoutes.SUPERUSER) { entry ->
                        SuperUserScreen(onOpenKpInstall = { openRoute(entry, AppRoutes.KP_INSTALL) })
                    }
                    composable(AppRoutes.MODULES) { entry ->
                        ModuleScreen(
                            onOpenBuiltinCore = { openRoute(entry, AppRoutes.HUI_CORE) },
                            onNavigateToWebUI = { name, path ->
                                openRoute(entry, "module_webui?name=" + android.net.Uri.encode(name) +
                                    "&path=" + android.net.Uri.encode(path))
                            }
                        )
                    }
                    composable(
                        route = AppRoutes.MODULE_WEBUI,
                        arguments = listOf(
                            navArgument("name") { type = NavType.StringType; defaultValue = "WebUI" },
                            navArgument("path") { type = NavType.StringType; defaultValue = "" }
                        )
                    ) { entry ->
                        ModuleWebUIScreen(
                            moduleName = entry.arguments?.getString("name") ?: "WebUI",
                            htmlPath = entry.arguments?.getString("path").orEmpty(),
                            onBack = { goBack(entry) }
                        )
                    }
                    composable(AppRoutes.THEME) { entry ->
                        ThemeSettingsScreen(onBack = { goBack(entry) })
                    }
                    composable(AppRoutes.LANGUAGE) { entry ->
                        LanguageSettingsScreen(onBack = { goBack(entry) })
                    }
                    composable(AppRoutes.ABOUT) { entry -> AboutScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.DIAGNOSTICS) { entry -> DiagnosticsScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.CRASH_LOG) { entry -> DiagnosticsScreen(onBack = { goBack(entry) }, startWithLogs = true) }
                    composable(AppRoutes.APPEARANCE_BACKUP) { entry -> AppearanceBackupScreen(onBack = { goBack(entry) }) }
                    composable(AppRoutes.MIGRATION_CHECK) { entry ->
                        MigrationCheckScreen(
                            onBack = { goBack(entry) },
                            onOpenKpInstall = { openRoute(entry, AppRoutes.KP_INSTALL) },
                            onAppearanceBackup = { openRoute(entry, AppRoutes.APPEARANCE_BACKUP) },
                            onModules = { openRoute(entry, AppRoutes.MODULES) },
                            onSuperuser = { openRoute(entry, AppRoutes.SUPERUSER) }
                        )
                    }
                    composable(AppRoutes.SETTINGS) { entry ->
                        SettingsScreen(
                            onNavigateToCore = { openRoute(entry, AppRoutes.HUI_CORE) },
                            onNavigateToTheme = { openRoute(entry, AppRoutes.THEME) },
                            onNavigateToLanguage = { openRoute(entry, AppRoutes.LANGUAGE) },
                            onNavigateToKernelModules = { openRoute(entry, AppRoutes.KERNEL_MODULES) },
                            onNavigateToEffects = { openRoute(entry, AppRoutes.EFFECTS) },
                            onNavigateToAbout = { openRoute(entry, AppRoutes.ABOUT) },
                            onNavigateToDiagnostics = { openRoute(entry, AppRoutes.DIAGNOSTICS) },
                            onNavigateToCrashLog = { openRoute(entry, AppRoutes.CRASH_LOG) },
                            onNavigateToAppearanceBackup = { openRoute(entry, AppRoutes.APPEARANCE_BACKUP) },
                            onNavigateToMigrationCheck = { openRoute(entry, AppRoutes.MIGRATION_CHECK) }
                        )
                    }
                }
            }

            } // Capture ends before the chrome, avoiding recursive backdrop recording.

            if (!hideBottomBar) {
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .height(topContentInset + 20.dp)
                        .huiBackdrop(chromeBackdrop, fadeBottom = 20.dp,
                            tint = Color(0xFF10151D).copy(alpha = 0.28f))
                )
            }
            if (showBottomBar) {
                Box(
                    Modifier.align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .fillMaxWidth()
                        .height(bottomNavigationHeight() + 56.dp)
                        .huiBackdrop(chromeBackdrop, fadeTop = 32.dp,
                            tint = Color(0xFF10151D).copy(alpha = 0.30f))
                )
                ModernBottomNavBar(
                    currentRoute = currentRoute,
                    onNavigate = { route ->
                        if (canNavigate(navBackStackEntry) && currentRoute != route) navController.navigate(route) {
                            popUpTo(AppRoutes.HOME) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }
}

/** Match the settings glass surface, with a quiet sliding selection and accessible tabs. */
@Composable
fun ModernBottomNavBar(currentRoute: String?, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    val navItems = remember(AppSettings.currentLanguage) {
        listOf(
            NavItem(AppRoutes.HOME, zakoString("主页"), Icons.Default.Home),
            NavItem(AppRoutes.TOOLS, zakoString("工具"), Icons.Default.Build),
            NavItem(AppRoutes.SUPERUSER, zakoString("超管"), Icons.Default.Security),
            NavItem(AppRoutes.MODULES, zakoString("模块"), Icons.Default.Extension),
            NavItem(AppRoutes.SETTINGS, zakoString("设置"), Icons.Default.Settings)
        )
    }
    val accent = AppSettings.accentColor.color
    val haptic = LocalHapticFeedback.current

    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val barHeight = bottomNavigationHeight()
    val latestNavigate by rememberUpdatedState(onNavigate)
    val selectedIndex = navItems.indexOfFirst { it.route == currentRoute }.let { if (it < 0) 0 else it }

    // 手指在导航条上横向拖动时，胶囊跟着走、滑到哪个就选哪个。
    // -1 表示当前没有拖拽，用选中的下标。
    var draggingIndex by remember { mutableIntStateOf(-1) }
    val targetIndex = if (draggingIndex >= 0) draggingIndex else selectedIndex

    // A single restrained indicator follows the selected or dragged tab.
    val bubblePos by animateFloatAsState(
        targetValue = targetIndex.toFloat(),
        animationSpec = if (HuiMotion.disabled()) snap() else spring(dampingRatio = 0.88f, stiffness = 360f),
        label = "bubblePos"
    )

    GlassCard(
        modifier = modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 18.dp)
            .widthIn(max = 600.dp)
            .fillMaxWidth()
            .height(barHeight)
            .pointerInput(navItems.size, isRtl) {
                fun indexAt(x: Float): Int {
                    val visualIndex = (x / size.width.coerceAtLeast(1) * navItems.size)
                        .toInt().coerceIn(0, navItems.lastIndex)
                    return if (isRtl) navItems.lastIndex - visualIndex else visualIndex
                }

                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        draggingIndex = indexAt(offset.x)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    onHorizontalDrag = { change, _ ->
                        val idx = indexAt(change.position.x)
                        if (idx != draggingIndex) {
                            draggingIndex = idx
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        change.consume()
                    },
                    onDragEnd = {
                        if (draggingIndex >= 0) latestNavigate(navItems[draggingIndex].route)
                        draggingIndex = -1
                    },
                    onDragCancel = { draggingIndex = -1 }
                )
            },
        shape = RoundedCornerShape(37.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Box(Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cell = size.width / navItems.size
            val centerX = (if (isRtl) navItems.size - bubblePos - 0.5f else bubblePos + 0.5f) * cell
            val inset = 7.dp.toPx()
            val indicatorWidth = (cell - 12.dp.toPx()).coerceAtLeast(0f)
            val indicatorHeight = (size.height - inset * 2).coerceAtLeast(0f)
            val topLeft = Offset(centerX - indicatorWidth / 2f, inset)
            val indicatorSize = Size(indicatorWidth, indicatorHeight)
            val radius = CornerRadius(indicatorHeight / 2f)
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.06f))
                ),
                topLeft = topLeft,
                size = indicatorSize,
                cornerRadius = radius
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.22f),
                topLeft = topLeft,
                size = indicatorSize,
                cornerRadius = radius,
                style = Stroke(width = 0.7.dp.toPx())
            )
        }

        Row(modifier = Modifier.fillMaxSize().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            navItems.forEach { item ->
                val isSelected = currentRoute == item.route

                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val iconScale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1f,
                    animationSpec = if (HuiMotion.disabled()) snap() else spring(dampingRatio = 0.5f, stiffness = 420f),
                    label = "navScale_${item.route}"
                )
                val contentColor by animateColorAsState(
                    targetValue = when {
                        isSelected -> accent
                        else -> Color.White.copy(alpha = 0.72f)
                    },
                    animationSpec = tween(HuiMotion.duration(200)),
                    label = "navColor_${item.route}"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            interactionSource = interactionSource,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            latestNavigate(item.route)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            item.icon,
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(22.dp).scale(iconScale)
                        )
                        ZakoText(
                            item.title,
                            color = contentColor,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        }
    }
}
