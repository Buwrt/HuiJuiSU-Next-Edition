package com.huijui.sunext.edition.core.root

/** A persisted display cache never establishes a live backend authorization. */
sealed interface RootPolicyState {
    data object Loading : RootPolicyState
    data class Confirmed(val manager: RootManager, val packages: Set<String>) : RootPolicyState
    data class Unsupported(val reason: String) : RootPolicyState
    data class Failed(val reason: String) : RootPolicyState

    val confirmedPackages: Set<String> get() = (this as? Confirmed)?.packages.orEmpty()
    val canManage: Boolean get() = this is Confirmed
    val detail: String get() = when (this) {
        Loading -> "正在核验底层授权，旧名单暂不显示。"
        is Confirmed -> when (KernelPatchBackend.currentMode()) {
            KernelPatchMode.MANAGER ->
                "Root 管理器模式 · 已从本应用专属内核（SuperCall）回读授权名单；" +
                    "密钥已隔离，APatch / FolkPatch 无法认证这份镜像，修改后会再次回读校验。"
            KernelPatchMode.COMPANION ->
                "辅助器模式 · 已从外部 KernelPatch 内核（SuperCall）回读授权名单；" +
                    "授权与 KPM 全部能力已开放，但名单与 APatch / FolkPatch 同域、能力受该内核限制。" +
                    "要成为独立管理器，请用本应用重新修补并刷入 boot。"
            // OFFLINE 时可能是 Magisk 等其它后端，沿用原描述
            KernelPatchMode.OFFLINE ->
                "已从 ${manager.displayName} 回读授权列表；修改后会再次校验。"
        }
        is Unsupported -> reason
        is Failed -> reason
    }
}

/** Reject malformed rows instead of presenting a failed/partial read as zero grants. */
internal fun parseGrantedUidRows(output: String): Set<Int>? {
    val uids = mutableSetOf<Int>()
    for (line in output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
        if (!line.startsWith("uid=")) return null
        val uid = line.removePrefix("uid=").toIntOrNull()?.takeIf { it >= 0 } ?: return null
        uids += uid
    }
    return uids
}

/** A backend snapshot must not be painted as current after Root becomes unconfirmed. */
internal fun RootPolicyState.forVerifiedRoot(status: HuiRootStatus, health: RootProbeHealth): RootPolicyState {
    if (this !is RootPolicyState.Confirmed) return this
    if (health.outcome == RootProbeOutcome.CHECKING) return RootPolicyState.Loading
    if (!health.isVerified) return RootPolicyState.Failed("Root 状态待确认，请重新核验授权。")
    val currentManager = (status as? HuiRootStatus.Working)?.manager
    if (currentManager != manager) return RootPolicyState.Failed("Root 提供者已变化或尚未确认，请重新核验授权。")
    return this
}

/** A completed request must match the final authoritative backend snapshot. */
internal fun RootPolicyState.confirmsGrant(packageName: String, granted: Boolean): Boolean =
    this is RootPolicyState.Confirmed && (packageName in packages) == granted
