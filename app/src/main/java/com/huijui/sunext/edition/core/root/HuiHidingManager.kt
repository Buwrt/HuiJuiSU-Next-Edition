package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Process-local visibility observations. They do not attest device-wide isolation. */
object HuiHidingManager {
    data class HidingStatus(
        val huiActive: Boolean,
        val pathVisible: Boolean,
        val deviceVisible: Boolean,
        val mountVisible: Boolean?,
        val kernelVisible: Boolean?,
        val isolatedAppCount: Int,
        val riskWarning: String?
    ) {
        /** Unknown observations must never become a successful hiding verdict. */
        val allHidden: Boolean get() = !pathVisible && !deviceVisible && mountVisible == false && kernelVisible == false
    }

    suspend fun getStatus(context: Context): HidingStatus = withContext(Dispatchers.IO) {
        val active = HuijuiGodLoader.isKernelRunning()
        val pathVisible = listOf("/data/adb/huijui", "/data/adb/huijuisu").any { File(it).exists() }
        val deviceVisible = File("/dev/huijui").exists()
        val mountVisible = visibleLines("/proc/self/mountinfo") { it.contains("huijui", ignoreCase = true) }
        val kernelVisible = visibleLines("/proc/modules") {
            it.substringBefore(' ') in setOf("hui_all", "huijui_phantom", "HUI")
        }
        HidingStatus(active, pathVisible, deviceVisible, mountVisible, kernelVisible,
            isolatedAppCount = 0,
            riskWarning = "这里只展示本管理器进程的可见范围；不能据此证明其他应用或设备完整性检测已被隔离。")
    }

    private fun visibleLines(path: String, matches: (String) -> Boolean): Boolean? = runCatching {
        File(path).bufferedReader().use { reader ->
            repeat(4096) {
                val line = reader.readLine() ?: return@use false
                if (matches(line)) return@use true
            }
            // A capped read is inconclusive when more records remain.
            if (reader.readLine() == null) false else null
        }
    }.getOrNull()

    /** Current HUI LKM exports no validated global mount-erasure command. */
    suspend fun clearMountsGlobal(): Boolean = false
}
