package com.huijui.sunext.edition.feature.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

internal enum class WallpaperMediaKind(val prefix: String, val extension: String, val maxBytes: Long) {
    IMAGE("image", "img", 16L * 1024 * 1024),
    VIDEO("video", "media", 128L * 1024 * 1024)
}

/** Private, bounded imports; old selected files remain untouched until a new file is usable. */
internal object WallpaperImportStore {
    private const val DIRECTORY = "wallpapers"

    suspend fun importWallpaper(context: Context, uri: Uri, kind: WallpaperMediaKind): String {
        var candidate: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val coroutine = currentCoroutineContext()
                coroutine.ensureActive()
                val mime = context.contentResolver.getType(uri)
                val prefix = if (kind == WallpaperMediaKind.IMAGE) "image/" else "video/"
                require(mime == null || mime.startsWith(prefix, ignoreCase = true)) { "所选文件类型与壁纸类型不符" }
                candidate = WallpaperFileTransaction.stage(
                    directory = File(context.filesDir, DIRECTORY), kind = kind,
                    openSource = { context.contentResolver.openInputStream(uri) },
                    checkActive = { coroutine.ensureActive() },
                    validate = { file ->
                        if (kind == WallpaperMediaKind.IMAGE) validateImage(file) else validateVideo(file)
                    }
                )
                coroutine.ensureActive()
                checkNotNull(candidate).absolutePath
            }
        } catch (failure: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { candidate?.delete() }
            throw failure
        }
    }

    /** Keep the last selection too: AppSettings.save() currently commits asynchronously. */
    suspend fun cleanUnused(context: Context, keepPaths: Set<String>) = withContext(Dispatchers.IO) {
        WallpaperFileTransaction.cleanUnused(File(context.filesDir, DIRECTORY), keepPaths)
    }

    suspend fun discard(context: Context, path: String?) = withContext(NonCancellable + Dispatchers.IO) {
        if (path != null) {
            val file = File(path)
            if (WallpaperFileTransaction.isOwned(File(context.filesDir, DIRECTORY), file)) file.delete()
        }
    }

    private fun validateImage(file: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取所选图片" }
        require(bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000L) { "图片分辨率过高" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1920) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IllegalArgumentException("图片解码失败")
        decoded.recycle()
    }

    private fun validateVideo(file: File) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(width > 0 && height > 0 && duration > 0) { "无法读取有效视频信息" }
            require(maxOf(width, height) <= 8192 && width.toLong() * height <= 35_000_000L) { "视频分辨率过高" }
        } finally {
            runCatching { retriever.release() }
        }
    }
}

/** File mechanics are separate so failures and cancellation can be tested without Android media APIs. */
internal object WallpaperFileTransaction {
    private val GENERATED_NAME = Regex("(?:image|video)_[0-9a-f-]{36}\\.(?:img|media)")

    fun stage(
        directory: File,
        kind: WallpaperMediaKind,
        openSource: () -> InputStream?,
        checkActive: () -> Unit = {},
        validate: (File) -> Unit
    ): File {
        check(directory.isDirectory || directory.mkdirs()) { "无法创建壁纸目录" }
        val temporary = File.createTempFile(".import_", ".tmp", directory)
        val target = File(directory, "${kind.prefix}_${UUID.randomUUID()}.${kind.extension}")
        var published = false
        try {
            checkActive()
            val source = openSource() ?: throw IOException("无法读取所选文件")
            var total = 0L
            source.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= kind.maxBytes) { "文件超过 ${kind.maxBytes / (1024 * 1024)} MB，请选择较小的文件" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(total > 0) { "所选文件为空" }
            checkActive()
            validate(temporary)
            checkActive()
            check(temporary.renameTo(target)) { "无法保存新壁纸" }
            published = true
            return target
        } finally {
            temporary.delete()
            if (!published) target.delete()
        }
    }

    fun isOwned(directory: File, file: File): Boolean = runCatching {
        GENERATED_NAME.matches(file.name) && file.isFile && file.canonicalFile.parentFile == directory.canonicalFile
    }.getOrDefault(false)

    fun cleanUnused(directory: File, keepPaths: Set<String>) {
        val keep = keepPaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        directory.listFiles()?.forEach { file ->
            if (isOwned(directory, file) && file.canonicalPath !in keep) file.delete()
        }
    }
}
