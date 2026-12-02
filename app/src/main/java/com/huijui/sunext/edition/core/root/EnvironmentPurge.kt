package com.huijui.sunext.edition.core.root

import android.content.Context

/**
 * Compatibility entry point for the retired automatic environment cleanup.
 * A local display cache cannot revoke backend grants; no cleanup or lock is performed here.
 */
object EnvironmentPurge {
    data class PurgeResult(
        val success: Boolean,
        val steps: List<String>,
        val logPath: String?
    )

    @Suppress("UNUSED_PARAMETER")
    suspend fun execute(context: Context, report: CheatSentinel.Report): PurgeResult = unavailableResult()

    internal fun unavailableResult() = PurgeResult(
        success = false,
        steps = listOf("未执行环境清理、撤销 Root 授权或锁定。请在实际 Root 后端核对并处理授权。"),
        logPath = null
    )

    /** Legacy cleanup locks are retired; stale persisted deadlines cannot block an upgrade. */
    fun isLocked(): Boolean = false

    fun remainingLockText(): String = "未锁定"

}
