package com.huijui.sunext.edition.feature.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

object CoreAppearanceStore {
    data class ImportResult(val ok: Boolean, val message: String, val appearance: CoreAppearance? = null)
    private const val PREFS = "hui_core_appearance"
    private const val DIRECTORY = "hui_core_appearance"

    fun load(context: Context): CoreAppearance {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return runCatching {
            CoreAppearance(
                dim = prefs.getFloat("dim", 0.48f),
                blurDp = prefs.getFloat("blur", 0f),
                palette = prefs.getString("palette", "moonlight").orEmpty(),
                compactCards = prefs.getBoolean("compact", false),
                wallpaperName = prefs.getString("wallpaper", null)
            ).normalized()
        }.getOrDefault(CoreAppearance())
    }

    fun save(context: Context, value: CoreAppearance): CoreAppearance = persist(context, value, false)

    /** Synchronous commits are used only on IO when an imported file must be kept or rolled back. */
    private fun persist(context: Context, value: CoreAppearance, awaitDisk: Boolean): CoreAppearance {
        val safe = value.normalized()
        val previous = if (awaitDisk) load(context) else null
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat("dim", safe.dim).putFloat("blur", safe.blurDp)
            .putString("palette", safe.palette).putBoolean("compact", safe.compactCards)
            .putString("wallpaper", safe.wallpaperName)
        if (awaitDisk) {
            if (!editor.commit()) {
                // commit() changes the in-memory preferences even when the disk write fails.
                // Restore that view before an uncommitted import is removed.
                val failure = IllegalStateException("无法保存壁纸设置，请检查应用存储空间")
                try {
                    persist(context, checkNotNull(previous), false)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (rollbackFailure: Exception) {
                    failure.addSuppressed(rollbackFailure)
                }
                throw failure
            }
        } else editor.apply()
        return safe
    }

    fun wallpaperFile(context: Context, appearance: CoreAppearance): File? {
        val name = appearance.normalized().wallpaperName ?: return null
        val root = File(context.filesDir, DIRECTORY).canonicalFile
        val file = File(root, name).canonicalFile
        return file.takeIf { it.parentFile == root && it.isFile && it.length() > 0 }
    }

    /** Stream and downsample once on IO. Never retain a large source bitmap in composition. */
    suspend fun importWallpaper(context: Context, uri: Uri, current: CoreAppearance): ImportResult =
        withContext(Dispatchers.IO) {
            val directory = File(context.filesDir, DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) {
                return@withContext ImportResult(false, "无法创建壁纸目录")
            }
            val id = UUID.randomUUID().toString()
            val source = File(directory, ".import_$id")
            val target = File(directory, "wallpaper_$id.jpg")
            var bitmap: Bitmap? = null
            var committed = false
            try {
                currentCoroutineContext().ensureActive()
                val type = context.contentResolver.getType(uri)
                require(type == null || type.startsWith("image/")) { "请选择静态图片" }
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@withContext ImportResult(false, "无法读取所选图片")
                input.use { stream ->
                    source.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= CoreAppearance.MAX_SOURCE_BYTES) { "图片超过 16 MB，请选择较小的图片" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(source.absolutePath, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "不是可读取的图片" }
                require(bounds.outWidth.toLong() * bounds.outHeight <= CoreAppearance.MAX_SOURCE_PIXELS) { "图片分辨率过高" }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > CoreAppearance.MAX_RENDER_EDGE) sample *= 2
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                currentCoroutineContext().ensureActive()
                bitmap = BitmapFactory.decodeFile(source.absolutePath, options)
                currentCoroutineContext().ensureActive()
                val decoded = bitmap ?: return@withContext ImportResult(false, "图片解码失败")
                // Camera JPEGs often store orientation in EXIF rather than pixel order.
                val orientation = runCatching {
                    ExifInterface(source.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                val transform = Matrix().apply {
                    when (orientation) {
                        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                        ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                        ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                        ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                        ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                        ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                        ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                    }
                }
                if (!transform.isIdentity) {
                    val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
                    if (upright !== decoded) decoded.recycle()
                    bitmap = upright
                }
                currentCoroutineContext().ensureActive()
                target.outputStream().use { output ->
                    require(bitmap!!.compress(Bitmap.CompressFormat.JPEG, 90, output)) { "保存壁纸失败" }
                }
                currentCoroutineContext().ensureActive()
                val appearance = persist(context, current.copy(wallpaperName = target.name), true)
                committed = true
                // Only our generated image names are eligible for removal.
                directory.listFiles()?.filter {
                    it != target && CoreAppearance(wallpaperName = it.name).normalized().wallpaperName != null
                }?.forEach { it.delete() }
                ImportResult(true, "模块壁纸已保存，重新打开仍会保留", appearance)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ImportResult(false, failure.message ?: "壁纸导入失败")
            } finally {
                bitmap?.recycle()
                source.delete()
                if (!committed) {
                    // A failed rollback must not leave preferences pointing at a deleted image.
                    // If the preference cannot be read, keep the candidate for later cleanup.
                    val referenced = try {
                        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .getString("wallpaper", null) == target.name
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        true
                    }
                    if (!referenced) target.delete()
                }
            }
        }

    suspend fun reset(context: Context): CoreAppearance = withContext(Dispatchers.IO) {
        val previous = load(context)
        currentCoroutineContext().ensureActive()
        persist(context, CoreAppearance(), true)
        wallpaperFile(context, previous)?.delete()
        CoreAppearance()
    }
}
