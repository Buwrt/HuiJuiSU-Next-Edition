package com.huijui.sunext.edition.core.utils

/** Sampling conditions never change the user's persisted opt-in. */
internal enum class SystemMonitorState { DISABLED, SCREEN_OFF, LOW_BATTERY, ACTIVE }

internal fun systemMonitorState(
    enabled: Boolean,
    interactive: Boolean,
    batteryPercent: Int
): SystemMonitorState = when {
    !enabled -> SystemMonitorState.DISABLED
    batteryPercent in 0..15 -> SystemMonitorState.LOW_BATTERY
    !interactive -> SystemMonitorState.SCREEN_OFF
    else -> SystemMonitorState.ACTIVE
}
