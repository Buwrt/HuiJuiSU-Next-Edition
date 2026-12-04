package com.huijui.sunext.edition.feature.settings

import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Code
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.BuildConfig
import com.huijui.sunext.edition.R
import com.huijui.sunext.edition.core.ui.component.GlassCard
import com.huijui.sunext.edition.core.ui.design.HuiSpace
import com.huijui.sunext.edition.core.ui.design.huiSecondary
import com.huijui.sunext.edition.core.ui.design.huiTertiary
import com.huijui.sunext.edition.core.ui.language.ZakoText
import com.huijui.sunext.edition.core.utils.AppSettings

/**
 * 独立「关于」页。
 *
 * 之前是一个 AlertDialog：空间局促、放不下 logo 和说明，玻璃材质也体现不出来。
 * 现在改成独立页面：整屏液态玻璃卡、顶部品牌区、下面三条可点击入口。
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val accent = AppSettings.accentColor.color

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HuiSpace.screen)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onBack() }
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White)
            ZakoText("返回", color = Color.White.copy(alpha = 0.70f), fontSize = 13.sp)
        }

        Spacer(Modifier.height(24.dp))

        // ── 品牌区 ──
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.5.dp, accent.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.hui_brand_image),
                    contentDescription = null,
                    modifier = Modifier.size(84.dp).clip(CircleShape)
                )
            }
            Spacer(Modifier.height(14.dp))
            ZakoText(AppIdentity.NAME, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            ZakoText(
                "${AppIdentity.NAME_EN} · ${BuildConfig.VERSION_NAME}",
                color = Color.White.huiTertiary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.height(10.dp))
            ZakoText(
                "设备状态 · 外观设置 · 工具导航 · 诊断记录",
                color = Color.White.huiSecondary,
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(26.dp))

        // ── 三个入口 ──
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AboutLink(
                    icon = Icons.Default.Code,
                    title = "GitHub 源码",
                    subtitle = "github.com/hhcdxii-ship-it/HuiJuiSU-Next-Edition",
                    accent = accent
                ) { open(context, "https://github.com/hhcdxii-ship-it/HuiJuiSU-Next-Edition") }

                AboutDivider()

                AboutLink(
                    icon = Icons.Default.Person,
                    title = "酷安主页",
                    subtitle = "coolapk.com/u/43549687",
                    accent = accent
                ) { open(context, "https://www.coolapk.com/u/43549687") }

                AboutDivider()

                AboutLink(
                    icon = Icons.Default.CloudDownload,
                    title = "项目发布记录",
                    subtitle = "GitHub Releases · 版本与发布说明",
                    accent = accent
                ) { open(context, "https://github.com/hhcdxii-ship-it/HuiJuiSU-Next-Edition/releases") }
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── 说明 ──
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZakoText("说明", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                ZakoText(
                    "由 ${AppIdentity.AUTHOR} 维护的 Android 管理界面。当前版本 ${BuildConfig.VERSION_NAME}；" +
                        "各项功能以页面显示的实际状态为准。",
                    color = Color.White.huiSecondary, fontSize = 11.sp, lineHeight = 17.sp
                )
                ZakoText(
                    "本应用是 KernelPatch / APatch 血统的内核级 Root 管理器：Root 由刷入的 " +
                        "kpimg 在内核态提供，经 SuperCall 认证后管理内核 su 授权名单与 KPM。" +
                        "界面与主题设置可独立使用；安装 APK 本身不会取得 Root，" +
                        "当前是否已获得内核级 Root 以首页的 SuperCall 回读状态为准。",
                    color = Color.White.huiSecondary, fontSize = 11.sp, lineHeight = 17.sp
                )
            }
        }

        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun AboutDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.6.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent)
                )
            )
    )
}

@Composable
private fun AboutLink(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            ZakoText(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            ZakoText(subtitle, color = Color.White.huiTertiary, fontSize = 10.sp, maxLines = 1)
        }
        ZakoText("›", color = Color.White.copy(alpha = 0.30f), fontSize = 18.sp)
    }
}

private fun open(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
    }
}
