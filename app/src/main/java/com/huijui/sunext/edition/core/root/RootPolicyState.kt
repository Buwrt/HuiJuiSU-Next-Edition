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
        is Confirmed -> if (manager in setOf(RootManager.HUIJUI, RootManager.HUIJUI_ULTRA)) {
            if (KernelPatchBackend.isManagedKernel()) {
                "已从本应用专属 KernelPatch 内核（SuperCall）回读授权名单；此镜像密钥已隔离，" +
                    "APatch / FolkPatch 无法认证，修改后会再次回读校验。"
            } else {
                "已从 KernelPatch 内核（SuperCall）回读授权名单；当前为外部管理器修补的内核，" +
                    "名单与 APatch / FolkPatch 同域。若要隔离，请用本应用重新修补并刷入 boot。"
            }
        } else {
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
