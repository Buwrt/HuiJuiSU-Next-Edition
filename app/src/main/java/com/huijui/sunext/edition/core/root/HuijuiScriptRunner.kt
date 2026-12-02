package com.huijui.sunext.edition.core.root

import android.content.Context

/** Legacy entry point delegates to the same verified, nonpersistent HUI LKM loader. */
object HuijuiScriptRunner {
    suspend fun runHotInstall(context: Context): HuijuiShell.CommandResult {
        val success = HuijuiGodLoader.loadLkmDirectly(context)
        val message = HuijuiGodLoader.lastMessage
        return HuijuiShell.CommandResult(success,
            if (success) listOf(message) else emptyList(),
            if (success) emptyList() else listOf(message))
    }
}
