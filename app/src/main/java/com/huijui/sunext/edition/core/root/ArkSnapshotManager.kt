package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Read-only access to legacy archives. Their format does not identify a compatible
 * backend or device, so extracting them as root is not a supported migration path.
 * Appearance migration uses the separate, validated AppearanceBackupStore.
 */
object ArkSnapshotManager {
    const val ARK_DIR = ArkSnapshotPolicy.DIRECTORY

    @Volatile var lastError: String? = null
        private set

    data class SnapshotInfo(
        val fileName: String,
        val path: String,
        val timestamp: Long,
        val sizeMb: String,
        /** Legacy inventory cannot prove what an archive contains. Always false. */
        val hasConfig: Boolean
    )

    /** Reading history never creates directories or extracts archive contents. */
    suspend fun listSnapshots(): List<SnapshotInfo> = withContext(Dispatchers.IO) {
        lastError = null
        val command = """
            test ! -L /sdcard/HuiJuiSU && test ! -L $ARK_DIR || exit 1
            for entry in $ARK_DIR/ark_????????_??????.huiark; do
              [ -f "${'$'}entry" ] && [ ! -L "${'$'}entry" ] || continue
              bytes=${'$'}(stat -c %s "${'$'}entry") || continue
              printf '%s\t%s\n' "${'$'}{entry##*/}" "${'$'}bytes"
            done
        """.trimIndent()
        val result = HuijuiShell.exec(command, timeoutMs = 8_000)
        if (!result.isSuccess) {
            lastError = "无法读取旧方舟清单，请确认 Root 授权和存储访问权限"
            return@withContext emptyList()
        }
        val timeFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { isLenient = false }
        ArkSnapshotPolicy.parseInventory(result.out).map { item ->
            val timestamp = runCatching {
                timeFormat.parse(item.fileName.removePrefix("ark_").removeSuffix(".huiark"))?.time ?: 0L
            }.getOrDefault(0L)
            SnapshotInfo(
                fileName = item.fileName,
                path = "$ARK_DIR/${item.fileName}",
                timestamp = timestamp,
                sizeMb = String.format(Locale.getDefault(), "%.1f MB", item.sizeBytes / 1024.0 / 1024.0),
                hasConfig = false
            )
        }.sortedByDescending { it.timestamp }
    }

    /** Kept for callers of the old API; no root commands or file writes occur. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun createSnapshot(context: Context, includeConfig: Boolean): Result<String> =
        Result.failure(UnsupportedOperationException(ArkSnapshotPolicy.BLOCKED_REASON))

    /** Never copy preferences, authorization caches, modules or boot settings from a legacy archive. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun restoreSnapshot(arkPath: String, context: Context): Result<String> =
        Result.failure(UnsupportedOperationException(ArkSnapshotPolicy.BLOCKED_REASON))

    /** Only an exact legacy archive directly inside the dedicated history directory may be removed. */
    suspend fun deleteSnapshot(path: String): Boolean = withContext(Dispatchers.IO) {
        if (!ArkSnapshotPolicy.isManagedPath(path)) return@withContext false
        val result = HuijuiShell.exec(
            "test ! -L /sdcard/HuiJuiSU && test ! -L $ARK_DIR && " +
                "test -f '$path' && test ! -L '$path' && rm -f '$path' && test ! -e '$path'",
            timeoutMs = 8_000
        )
        result.isSuccess
    }
}
