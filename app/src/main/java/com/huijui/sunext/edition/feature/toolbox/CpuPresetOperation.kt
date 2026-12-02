package com.huijui.sunext.edition.feature.toolbox

/** A preset succeeds only when both requested backend changes succeed. */
internal suspend fun applyCpuPreset(
    performanceMode: Boolean,
    governor: String,
    setPerformanceMode: suspend (Boolean) -> Boolean,
    setGovernor: suspend (String) -> Boolean
): Boolean {
    if (!setPerformanceMode(performanceMode)) return false
    return setGovernor(governor)
}
