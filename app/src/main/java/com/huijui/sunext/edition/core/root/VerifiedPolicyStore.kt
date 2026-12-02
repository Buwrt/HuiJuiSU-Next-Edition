package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Backend reads belong to the Root environment in which they started. */
internal data class PolicyReadLease(val generation: Long, val manager: RootManager)

/**
 * Synchronous publication keeps all readers, including background counters, on the same truth.
 * A failed/changed Root environment discards the old grants; successful retries cannot revive them.
 */
internal class VerifiedPolicyStore(
    private val onPublished: (RootPolicyState) -> Unit = {}
) {
    private val monitor = Any()
    private var generation = 0L
    private var rootStatus: HuiRootStatus = HuiRootStatus.Unknown
    private var rootHealth = RootProbeHealth()
    private var lastVerifiedManager: RootManager? = null
    private var rawState: RootPolicyState = RootPolicyState.Loading
    private val published = MutableStateFlow<RootPolicyState>(RootPolicyState.Loading)
    val state: StateFlow<RootPolicyState> = published.asStateFlow()

    fun updateRoot(status: HuiRootStatus, health: RootProbeHealth): RootPolicyState = synchronized(monitor) {
        rootStatus = status
        rootHealth = health
        val manager = verifiedManager()
        if (health.outcome != RootProbeOutcome.CHECKING) {
            if (manager == null || (lastVerifiedManager != null && lastVerifiedManager != manager)) {
                generation++
                rawState = RootPolicyState.Failed("Root 环境已变化或尚未确认，请重新核验授权。")
            }
            lastVerifiedManager = manager
        }
        publish()
    }

    fun beginRead(requireConfirmed: Boolean = false): PolicyReadLease? = synchronized(monitor) {
        val manager = verifiedManager()
        if (manager == null || (requireConfirmed && rawState !is RootPolicyState.Confirmed)) {
            rawState = RootPolicyState.Failed("Root 与授权列表尚未核验，请刷新后再修改。")
            publish()
            return@synchronized null
        }
        rawState = RootPolicyState.Loading
        publish()
        PolicyReadLease(generation, manager)
    }

    fun complete(lease: PolicyReadLease, result: RootPolicyState): RootPolicyState = synchronized(monitor) {
        if (lease.generation != generation) {
            return@synchronized RootPolicyState.Failed("Root 环境已变化，旧授权操作未作为当前结果，请重新核验。")
        }
        rawState = when {
            verifiedManager() != lease.manager ->
                RootPolicyState.Failed("Root 状态已变化，本次授权结果未作为当前状态，请重新核验。")
            result is RootPolicyState.Confirmed && result.manager != lease.manager ->
                RootPolicyState.Failed("授权后端已变化，请重新核验授权。")
            else -> result
        }
        publish()
    }

    private fun verifiedManager(): RootManager? =
        (rootStatus as? HuiRootStatus.Working)?.manager?.takeIf { rootHealth.isVerified }

    private fun publish(): RootPolicyState {
        val visible = rawState.forVerifiedRoot(rootStatus, rootHealth)
        published.value = visible
        onPublished(visible)
        return visible
    }
}
