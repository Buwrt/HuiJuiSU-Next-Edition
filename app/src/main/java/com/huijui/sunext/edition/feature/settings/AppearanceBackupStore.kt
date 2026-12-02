package com.huijui.sunext.edition.feature.settings

import android.content.Context
import android.net.Uri
import com.huijui.sunext.edition.core.ui.language.HuiStrings
import com.huijui.sunext.edition.core.utils.AccentColor
import com.huijui.sunext.edition.core.utils.AnimationStyle
import com.huijui.sunext.edition.core.utils.AppSettings
import com.huijui.sunext.edition.core.utils.MaterialStyle
import com.huijui.sunext.edition.core.utils.WallpaperScaleMode
import com.huijui.sunext.edition.feature.core.CoreAppearanceStore
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** SAF streams stay on IO; only validated appearance fields can reach the settings stores. */
internal object AppearanceBackupStore {
    suspend fun capture(context: Context): AppearanceBackup {
        val core = withContext(Dispatchers.IO) { CoreAppearanceStore.load(context) }
        return withContext(Dispatchers.Main.immediate) {
            AppearanceBackupCodec.validate(AppearanceBackup(
                accent = AppSettings.accentColor.name, material = AppSettings.materialStyle.name,
                animation = AppSettings.animationStyle.name, animationScale = AppSettings.animationSpeedScale,
                cornerRadius = AppSettings.cardCornerRadius, wallpaperDim = AppSettings.wallpaperDimAlpha,
                wallpaperScale = AppSettings.wallpaperScaleMode.name,
                language = HuiStrings.modeOf(AppSettings.currentLanguage).name,
                coreDim = core.dim, coreBlur = core.blurDp, corePalette = core.palette, coreCompact = core.compactCards
            ))
        }
    }

    suspend fun read(context: Context, uri: Uri): AppearanceBackup = withContext(Dispatchers.IO) {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        val input = context.contentResolver.openInputStream(uri) ?: error("无法打开所选备份")
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                require(bytes.size() + count <= AppearanceBackupCodec.MAX_BYTES) { "外观备份超过 64 KiB" }
                bytes.write(buffer, 0, count)
            }
        }
        currentCoroutineContext().ensureActive()
        AppearanceBackupCodec.decode(bytes.toByteArray())
    }

    suspend fun write(context: Context, uri: Uri, value: AppearanceBackup) = withContext(Dispatchers.IO) {
        val bytes = AppearanceBackupCodec.encode(value)
        currentCoroutineContext().ensureActive()
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法创建备份文件")
        output.use { stream ->
            currentCoroutineContext().ensureActive()
            stream.write(bytes)
            stream.flush()
        }
    }

    suspend fun apply(context: Context, value: AppearanceBackup) {
        val safe = AppearanceBackupCodec.validate(value)
        // Load at confirmation time so the selected wallpaper is preserved, not an earlier preview copy.
        val currentCore = withContext(Dispatchers.IO) { CoreAppearanceStore.load(context) }
        withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            val accent = AccentColor.valueOf(safe.accent)
            val material = MaterialStyle.valueOf(safe.material)
            val animation = AnimationStyle.valueOf(safe.animation)
            val scale = WallpaperScaleMode.valueOf(safe.wallpaperScale)
            // Both existing save APIs enqueue disk work asynchronously. No suspension splits this update.
            CoreAppearanceStore.save(context, currentCore.copy(
                dim = safe.coreDim, blurDp = safe.coreBlur,
                palette = safe.corePalette, compactCards = safe.coreCompact
            ))
            AppSettings.accentColor = accent
            AppSettings.materialStyle = material
            AppSettings.animationStyle = animation
            AppSettings.animationSpeedScale = safe.animationScale
            AppSettings.cardCornerRadius = safe.cornerRadius
            AppSettings.wallpaperDimAlpha = safe.wallpaperDim
            AppSettings.wallpaperScaleMode = scale
            AppSettings.currentLanguage = safe.language
            AppSettings.save()
            check(AppSettings.flushPending()) { "外观已应用，设置保存需要重试；请稍后再次应用" }
        }
    }
}
