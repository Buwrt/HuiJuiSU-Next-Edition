package com.huijui.sunext.edition.core.root

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Creates private flash staging files without trusting a picker-supplied display name. */
internal object FlashFileStager {
    /** Refuse oversized streams while copying, before they can fill the app cache. */
    fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long = FlashImagePolicy.MAX_IMAGE_BYTES): Long {
        require(maxBytes in 1..FlashImagePolicy.MAX_IMAGE_BYTES)
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return copied
            if (count == 0) continue
            check(count.toLong() <= maxBytes - copied) { "镜像超过大小限制（最多 ${maxBytes / 1024 / 1024} MiB）" }
            output.write(buffer, 0, count)
            copied += count
        }
    }

    fun create(cacheDir: File): File {
        check(cacheDir.isDirectory || cacheDir.mkdirs()) { "无法创建镜像暂存目录" }
        return File.createTempFile("hui-flash-", ".img", cacheDir)
    }
}
