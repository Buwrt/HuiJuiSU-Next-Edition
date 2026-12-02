package com.huijui.sunext.edition.feature.settings

import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.huijui.sunext.edition.core.ui.language.zakoString
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.twotone.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.component.HuiFrostedScaffold
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ThemeSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isHighAndroidVersion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    // 🚀 7.4 段：删掉了强制改材质的 LaunchedEffect
    //    原逻辑：无壁纸时静默把 materialStyle 改成 NONE，用户手动选的玻璃效果被偷偷抹掉
    //    新逻辑：保留用户选择，在材质选项里给温和提示（见下文材质风格区）

    var wallpaperBusy by remember { mutableStateOf(false) }
    var themeDirty by remember { mutableStateOf(false) }
    fun savePendingTheme() {
        if (themeDirty) {
            AppSettings.save()
            if (AppSettings.flushPending()) themeDirty = false
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) savePendingTheme()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            savePendingTheme()
        }
    }
    fun importWallpaper(uri: Uri, kind: WallpaperMediaKind) {
        if (wallpaperBusy) return
        savePendingTheme()
        wallpaperBusy = true
        scope.launch {
            var imported: String? = null
            var applied = false
            val previousPaths = setOfNotNull(AppSettings.customImagePath, AppSettings.customVideoPath)
            try {
                val path = WallpaperImportStore.importWallpaper(context, uri, kind)
                imported = path
                AppSettings.customImagePath = path.takeIf { kind == WallpaperMediaKind.IMAGE }
                AppSettings.customVideoPath = path.takeIf { kind == WallpaperMediaKind.VIDEO }
                AppSettings.wallpaperType = if (kind == WallpaperMediaKind.IMAGE) WallpaperType.IMAGE else WallpaperType.VIDEO
                AppSettings.save()
                applied = true
                WallpaperImportStore.cleanUnused(context, previousPaths + path)
                Toast.makeText(context, zakoString("壁纸已更新"), Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Toast.makeText(context, failure.message ?: zakoString("壁纸导入失败"), Toast.LENGTH_LONG).show()
            } finally {
                if (!applied) WallpaperImportStore.discard(context, imported)
                wallpaperBusy = false
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importWallpaper(uri, WallpaperMediaKind.VIDEO)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importWallpaper(uri, WallpaperMediaKind.IMAGE)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 🚀 7.4 段：本页遮罩用 wallpaperDimAlpha，滑条实时生效（其他页面在第 8 条统一改）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy((AppSettings.wallpaperDimAlpha * 0.7f).coerceIn(0f, 1f)),
                            Color.Black.copy((AppSettings.wallpaperDimAlpha * 1.4f).coerceIn(0f, 1f))
                        )
                    )
                )
        )

        HuiFrostedScaffold(
            modifier = Modifier.padding(horizontal = 20.dp),
            topBar = {
                Column {
                    Spacer(modifier = Modifier.height(HuiSpace.s))
                    HuiTopBar(
                        title = "主题设置",
                        subtitle = "THEME · 外观与材质",
                        onBack = onBack
                    )
                    Spacer(modifier = Modifier.height(HuiSpace.m))
                    if (wallpaperBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AppSettings.accentColor.color)
                        ZakoText("正在验证并导入壁纸… 返回可取消", color = Color.White.copy(0.65f), fontSize = 11.sp,
                            modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        ) { topInset ->
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(top = topInset, bottom = 60.dp)
            ) {
                // ================= 壁纸类型 =================
                item {
                    SettingsGroup(title = "壁纸类型") {
                        ThemeOptionRow(
                            "动态视频 (MP4)",
                            "60帧极致渲染，最耗电",
                            AppSettings.wallpaperType == WallpaperType.VIDEO,
                            !wallpaperBusy
                        ) {
                            AppSettings.wallpaperType = WallpaperType.VIDEO
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "静态图片 (JPG/PNG)",
                            "纯净省电，适合日常使用",
                            AppSettings.wallpaperType == WallpaperType.IMAGE,
                            !wallpaperBusy
                        ) {
                            AppSettings.wallpaperType = WallpaperType.IMAGE
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "无壁纸 (纯黑)",
                            "极致性能，回归极客本质",
                            AppSettings.wallpaperType == WallpaperType.NONE,
                            !wallpaperBusy
                        ) {
                            AppSettings.wallpaperType = WallpaperType.NONE
                            AppSettings.save()
                        }

                        HorizontalDivider(
                            color = Color.White.copy(0.1f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )

                        // 自定义壁纸操作区
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Button(
                                onClick = { videoPicker.launch("video/*") }, enabled = !wallpaperBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(0.1f)),
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    Icons.TwoTone.VideoFile,
                                    null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                ZakoText("选动态壁纸", fontSize = 12.sp, color = Color.White)
                            }
                            Button(
                                onClick = { imagePicker.launch("image/*") }, enabled = !wallpaperBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(0.1f)),
                                modifier = Modifier.weight(1f).height(44.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    Icons.TwoTone.Image,
                                    null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                ZakoText("选静态壁纸", fontSize = 12.sp, color = Color.White)
                            }
                        }

                        ZakoText("图片最大 16 MB，视频最大 128 MB。导入失败会保留原壁纸。", color = Color.White.copy(0.45f), fontSize = 10.sp)
                        if (AppSettings.customVideoPath != null || AppSettings.customImagePath != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                enabled = !wallpaperBusy,
                                onClick = {
                                    AppSettings.clearCustomWallpaper()
                                    Toast.makeText(context, com.huijui.sunext.edition.core.ui.language.zakoString("壁纸已清除"), Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF44336).copy(0.2f)),
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    Icons.TwoTone.Delete,
                                    null,
                                    tint = Color(0xFFF44336),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                ZakoText("清除当前自定义壁纸", fontSize = 14.sp, color = Color(0xFFF44336))
                            }
                        }
                    }
                }

                // ================= 壁纸暗化程度 =================
                item {
                    val isDimEnabled = AppSettings.wallpaperType != WallpaperType.NONE
                    SettingsGroup(title = "壁纸暗化程度", enabled = isDimEnabled) {
                        ZakoText(
                            text = if (isDimEnabled) "壁纸亮度: ${((1f - AppSettings.wallpaperDimAlpha) * 100).toInt()}%"
                            else "无壁纸模式下不可用",
                            color = Color.White.copy(0.85f),
                            fontSize = 12.sp
                        )
                        Slider(
                            value = AppSettings.wallpaperDimAlpha,
                            onValueChange = { AppSettings.wallpaperDimAlpha = it; themeDirty = true },
                            onValueChangeFinished = { savePendingTheme() },
                            valueRange = 0.0f..0.9f,
                            enabled = isDimEnabled,
                            colors = SliderDefaults.colors(
                                thumbColor = if (isDimEnabled) AppSettings.accentColor.color else Color.Gray,
                                activeTrackColor = if (isDimEnabled) AppSettings.accentColor.color else Color.Gray
                            )
                        )
                        // 🚀 7.4 段：小字说明暗化只在本页实时生效，其他页第 8 条统一改
                        ZakoText(
                            text = "暗化设置会应用于管理器背景，并在离开页面时保存。",
                            color = Color.White.copy(0.4f),
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        )
                    }
                }

                // ================= 材质风格 =================
                item {
                    SettingsGroup(title = "材质风格") {
                        ThemeOptionRow(
                            "液态玻璃",
                            "流动高光带 + 亮边，质感最强（持续动画，略耗电）",
                            AppSettings.materialStyle == MaterialStyle.LIQUID_GLASS,
                            true
                        ) {
                            AppSettings.materialStyle = MaterialStyle.LIQUID_GLASS
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "柔光玻璃",
                            "低对比漫反射，边界几乎消失，久看不累",
                            AppSettings.materialStyle == MaterialStyle.SOFT_GLASS,
                            true
                        ) {
                            AppSettings.materialStyle = MaterialStyle.SOFT_GLASS
                            AppSettings.save()
                        }
                        // 🚀 7.4 段：去掉 "Haze" 字样（我们根本没用 Haze）
                        //    无壁纸时不再静默强制改材质，改成提示，让用户自己决定
                        ThemeOptionRow(
                            "毛玻璃",
                            if (!isHighAndroidVersion) "您的系统低于 Android 12，不支持此特效"
                            else "原生 Brush 实现，通透质感",
                            AppSettings.materialStyle == MaterialStyle.GLASS,
                            isHighAndroidVersion
                        ) {
                            if (AppSettings.wallpaperType == WallpaperType.NONE) {
                                Toast.makeText(context, com.huijui.sunext.edition.core.ui.language.zakoString("无壁纸模式下玻璃效果无意义，但你的选择会被保留"), Toast.LENGTH_LONG).show()
                            }
                            AppSettings.materialStyle = MaterialStyle.GLASS
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "纯色半透明",
                            if (AppSettings.wallpaperType == WallpaperType.NONE) "无壁纸时不可用"
                            else "纯原生渐变，性能极高",
                            AppSettings.materialStyle == MaterialStyle.SOLID,
                            AppSettings.wallpaperType != WallpaperType.NONE
                        ) {
                            if (AppSettings.wallpaperType == WallpaperType.NONE) {
                                Toast.makeText(context, com.huijui.sunext.edition.core.ui.language.zakoString("请先设置壁纸！"), Toast.LENGTH_SHORT).show()
                            } else {
                                AppSettings.materialStyle = MaterialStyle.SOLID
                                AppSettings.save()
                            }
                        }
                        ThemeOptionRow(
                            "极简无材质",
                            "完全没有背景，全靠内容",
                            AppSettings.materialStyle == MaterialStyle.NONE,
                            true
                        ) {
                            AppSettings.materialStyle = MaterialStyle.NONE
                            AppSettings.save()
                        }
                    }
                }

                // ================= 卡片圆角 =================
                item {
                    SettingsGroup(title = "卡片圆角") {
                        ZakoText(
                            "当前: ${AppSettings.cardCornerRadius.toInt()} dp",
                            color = Color.White.copy(0.85f),
                            fontSize = 12.sp
                        )
                        Slider(
                            value = AppSettings.cardCornerRadius,
                            onValueChange = { AppSettings.cardCornerRadius = it; themeDirty = true },
                            onValueChangeFinished = { savePendingTheme() },
                            valueRange = 0f..40f,
                            colors = SliderDefaults.colors(
                                thumbColor = AppSettings.accentColor.color,
                                activeTrackColor = AppSettings.accentColor.color
                            )
                        )
                    }
                }

                // ================= 强调色 =================
                item {
                    SettingsGroup(title = "强调色") {
                        Row(
                            horizontalArrangement = Arrangement.SpaceAround,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                        ) {
                            AccentColor.values().forEach { accent ->
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(accent.color)
                                        .border(
                                            if (AppSettings.accentColor == accent) 3.dp else 0.dp,
                                            Color.White,
                                            CircleShape
                                        )
                                        .clickable {
                                            AppSettings.accentColor = accent
                                            AppSettings.save()
                                        }
                                )
                            }
                        }
                    }
                }

                // ================= 过渡动画 =================
                item {
                    SettingsGroup(title = "过渡动画") {
                        ThemeOptionRow(
                            "弹簧物理回弹 (Spring)",
                            "Q弹有力，最推荐",
                            AppSettings.animationStyle == AnimationStyle.SPRING,
                            true
                        ) {
                            AppSettings.animationStyle = AnimationStyle.SPRING
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "平滑过渡 (Smooth)",
                            "线性过渡，干练不拖沓",
                            AppSettings.animationStyle == AnimationStyle.SMOOTH,
                            true
                        ) {
                            AppSettings.animationStyle = AnimationStyle.SMOOTH
                            AppSettings.save()
                        }
                        ThemeOptionRow(
                            "无动画",
                            "瞬间切换，极度省电",
                            AppSettings.animationStyle == AnimationStyle.NONE,
                            true
                        ) {
                            AppSettings.animationStyle = AnimationStyle.NONE
                            AppSettings.save()
                        }
                    }
                }

                // ================= 全局动画速度 =================
                item {
                    SettingsGroup(title = "全局动画速度") {
                        ZakoText(
                            "当前: ${AppSettings.animationSpeedScale}x",
                            color = Color.White.copy(0.85f),
                            fontSize = 12.sp
                        )
                        Slider(
                            value = AppSettings.animationSpeedScale,
                            onValueChange = { AppSettings.animationSpeedScale = it; themeDirty = true },
                            onValueChangeFinished = { savePendingTheme() },
                            valueRange = 0.5f..2.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = AppSettings.accentColor.color,
                                activeTrackColor = AppSettings.accentColor.color
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ThemeOptionRow(
    title: String,
    desc: String,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onClick() }
            .alpha(if (enabled) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isSelected) Icons.TwoTone.RadioButtonChecked else Icons.TwoTone.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (isSelected) AppSettings.accentColor.color else Color.White.copy(0.75f),
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            ZakoText(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            ZakoText(desc, color = Color.White.copy(0.75f), fontSize = 12.sp)
        }
    }
}

@Composable
fun SettingsGroup(
    title: String,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ZakoText(
            title,
            color = if (enabled) Color.White.copy(0.85f) else Color.White.copy(0.3f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
        )
        // 🚀 7.4 段确认：GlassCard 内部已有 padding(20dp)，这里不再叠加 padding
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                content()
            }
        }
    }
}
