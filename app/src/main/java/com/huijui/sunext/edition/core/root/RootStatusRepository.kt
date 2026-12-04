package com.huijui.sunext.edition.core.root

import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * HUI 引擎的实际工作形态。
 *
 * 这是这次重构的核心：**状态必须由「引擎」决定，不能由「扫到哪个管理器」决定。**
 *
 * 旧逻辑拿 `RootManagerDetector` 的结果直接当标题：
 * ```
 * detected == HUIJUI -> "工作中 (HUI)"
 * else              -> "工作中 (${shortName} 兼容)"
 * ```
 * 于是出现两种自相矛盾的显示：
 *   · HUI 的 socket 明明在回 uid=0，但系统里同时存在 kernelsu.ko 的痕迹，
 *     detector 返回 KERNELSU → 标题写成「工作中 (KSU 兼容)」，把自己否定了；
 *   · 只有 HUI 的安装目录残留、引擎根本没起来，detector 仍可能返回 HUIJUI
 *     → 标题写成「工作中 (HUI)」，骗了用户。
 *
 * 现在分成互斥形态；KernelPatch 部分再按 [KernelPatchMode] 区分「管理器」与「辅助器」。
 */
enum class HuiEngine {
    /** 完整 Root 管理器：本应用专属内核（hj1.* 派生密钥）在线。 */
    KERNEL_PATCH,

    /** 辅助器：外部 KernelPatch 内核在线，全部能力开放但全程标注。 */
    KERNEL_PATCH_COMPANION,

    /** 纯血：HUI socket 有响应，且没有别的管理器插一脚。 */
    HUI_NATIVE,

    /** 叠加：HUI 在跑，但同时还检测到别的管理器（KSU/Magisk…）。 */
    HUI_ALONGSIDE,

    /** 残留：有 HUI 的安装痕迹（包/目录），但引擎没响应 —— 通常是刷了一半或模块没加载。 */
    HUI_STALE,

    /** 借用：HUI 完全没起来，Root 是别的管理器给的。 */
    BORROWED
}

sealed interface HuiRootStatus {
    /** 还没探测过。 */
    data object Unknown : HuiRootStatus

    /** 确认没有 Root。 */
    data object NotRooted : HuiRootStatus

    /** 作弊哨兵触发的环境锁定。 */
    data class Locked(val until: Long) : HuiRootStatus

    /** 工作中。 */
    data class Working(
        val engine: HuiEngine,
        val manager: RootManager,
        val detail: String
    ) : HuiRootStatus

    val isWorking: Boolean get() = this is Working
}

/**
 * Root 状态唯一真相源。
 *
 * 探测策略：
 *   1. 同代请求共享一个在途探测，强制刷新也不会重复弹出授权请求。
 *   2. 1.2s 节流，避免主页刷新按钮被连点打成风暴。
 *   3. 探测超时标记「待确认」，保留历史确认时间（超时 ≠ 没权限）。
 *   4. 「未 Root」需要连续两次确认才落地，防止守护进程重启瞬间的假阴性闪屏。
 *   5. 管理器类型单独 60s 缓存 —— 这东西变化极慢，没必要每次都查。
 */
object RootStatusRepository {

    private const val THROTTLE_MS = 1_200L
    private const val PROBE_TIMEOUT_MS = 4_500L
    private const val MANAGER_TTL_MS = 60_000L
    private const val MANAGER_TIMEOUT_MS = 1_500L

    private val _status = MutableStateFlow<HuiRootStatus>(HuiRootStatus.Unknown)
    val status: StateFlow<HuiRootStatus> = _status.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _probeHealth = MutableStateFlow(RootProbeHealth())
    val probeHealth: StateFlow<RootProbeHealth> = _probeHealth.asStateFlow()

    private var failedAttempts = 0

    private var cachedManager: RootManager? = null
    private var managerCheckedAt = 0L

    private data class ManagerObservation(val manager: RootManager, val checkedAtElapsedMs: Long)
    private data class Observation(
        val engine: RootEngineVerifier.EngineStatus,
        val provider: ManagerObservation
    )

    private val coordinator: SharedProbeCoordinator<HuiRootStatus> = SharedProbeCoordinator(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        clock = { android.os.SystemClock.elapsedRealtime() },
        throttleMs = THROTTLE_MS,
        current = { _status.value },
        onStarted = {
            _isRefreshing.value = true
            recordHealth(RootProbeOutcome.CHECKING, "正在检查 Root 授权")
        },
        perform = ::observeAndCommit,
        onFailure = {
            markUnconfirmed(RootProbeOutcome.FAILED, "Root 状态读取失败，请重试或查看本地诊断")
        },
        onCancelled = {
            markUnconfirmed(RootProbeOutcome.CANCELLED, "检查已取消，请重新刷新")
        },
        onFinished = { _isRefreshing.value = false }
    )

    suspend fun refresh(force: Boolean = false): HuiRootStatus = coordinator.refresh(force)

    private suspend fun observeAndCommit(lease: ProbeLease) {
        if (EnvironmentPurge.isLocked()) {
            coordinator.commit(lease) { markLocked() }
            return
        }
        // The shared worker is independent of any one screen, but remains bounded.
        val observation = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            val engine = RootEngineVerifier.checkStatus()
            val provider = if ((engine.isWorking || engine.kernelPatchActive) && engine.observationComplete) {
                withTimeoutOrNull(MANAGER_TIMEOUT_MS) { observeManager() }
                    ?: ManagerObservation(RootManager.UNKNOWN, 0L)
            } else ManagerObservation(RootManager.UNKNOWN, 0L)
            Observation(engine, provider)
        }
        // No observations, cache entries or health flags may escape this generation check.
        coordinator.commit(lease) { applyObservation(observation) }
    }

    private fun applyObservation(observation: Observation?) {
        val engine = observation?.engine
        if (EnvironmentPurge.isLocked() || engine?.mode == "LOCKED") {
            markLocked()
            return
        }
        // SuperCall 认证通过是比 shell `id` 更强的证据；即使 id 命令超时/被截断，
        // 也不该把已激活的 KernelPatch 内核显示成「状态待确认」。
        if (engine == null || (!engine.observationComplete && !engine.kernelPatchActive)) {
            markUnconfirmed(RootProbeOutcome.INCOMPLETE,
                "检测超时或授权尚未完成，请在原管理器确认授权后重试")
            return
        }
        if (!engine.isWorking && !engine.kernelPatchActive) {
            failedAttempts++
            cachedManager = null
            managerCheckedAt = 0L
            _status.value = rootStatusAfterNegative(
                hadVerifiedRoot = _probeHealth.value.lastConfirmedAtElapsedMs != null,
                consecutiveFailures = failedAttempts
            )
            AppSettings.hasRoot = false
            recordHealth(RootProbeOutcome.NOT_GRANTED, engine.message)
            return
        }

        failedAttempts = 0
        val provider = observation.provider
        val manager = provider.manager
        cachedManager = manager.takeUnless { it == RootManager.UNKNOWN || it == RootManager.NONE }
        managerCheckedAt = if (cachedManager == null) 0L else provider.checkedAtElapsedMs
        val engineKind = classifyEngine(engine, manager)
        val working = HuiRootStatus.Working(
            engine = engineKind,
            manager = manager,
            detail = describe(engineKind, manager, engine)
        )
        _status.value = working
        AppSettings.hasRoot = true
        recordHealth(RootProbeOutcome.VERIFIED, working.detail)
    }

    private fun recordHealth(outcome: RootProbeOutcome, detail: String) {
        _probeHealth.value = _probeHealth.value.record(outcome, android.os.SystemClock.elapsedRealtime(), detail)
        SuperUserRepository.onRootObservation(_status.value, _probeHealth.value)
    }

    private fun markUnconfirmed(outcome: RootProbeOutcome, detail: String): HuiRootStatus {
        failedAttempts = 0
        _status.value = HuiRootStatus.Unknown
        AppSettings.hasRoot = false
        recordHealth(outcome, detail)
        return _status.value
    }

    private fun markLocked(): HuiRootStatus.Locked {
        val locked = HuiRootStatus.Locked(AppSettings.cheatLockUntil)
        _status.value = locked
        AppSettings.hasRoot = false
        failedAttempts = 0
        recordHealth(RootProbeOutcome.LOCKED, "环境处于锁定状态，请先处理授权限制")
        return locked
    }

    /** Native identity comes from a confirmed root-capable kernel channel, not package names. */
    private fun classifyEngine(
        engine: RootEngineVerifier.EngineStatus,
        manager: RootManager
    ): HuiEngine {
        val foreign = manager !in setOf(
            RootManager.HUIJUI, RootManager.HUIJUI_ULTRA, RootManager.UNKNOWN, RootManager.NONE
        )
        return when {
            // SuperCall 认证通过优先级最高，但必须区分「自己的内核」与
            // 「外部内核」：前者是完整 Root 管理器，后者只是辅助器形态。
            engine.kernelPatchActive -> if (engine.kernelPatchMode.isManager)
                HuiEngine.KERNEL_PATCH else HuiEngine.KERNEL_PATCH_COMPANION
            engine.huiRootVerified ->
                if (foreign) HuiEngine.HUI_ALONGSIDE else HuiEngine.HUI_NATIVE
            engine.huiSocketUp || manager == RootManager.HUIJUI || manager == RootManager.HUIJUI_ULTRA ->
                HuiEngine.HUI_STALE
            else -> HuiEngine.BORROWED
        }
    }

    private fun describe(
        kind: HuiEngine,
        manager: RootManager,
        engine: RootEngineVerifier.EngineStatus
    ): String = when (kind) {
        HuiEngine.KERNEL_PATCH, HuiEngine.KERNEL_PATCH_COMPANION -> buildString {
            val mode = engine.kernelPatchMode
            append(mode.publicLabel)
                .append(if (mode.isManager) " · 本应用专属内核在线" else " · 外部内核在线")
                .append(" · 补丁 0.13.9 · SuperCall 认证通过")
            // sc_kp_ver 返回内核补丁版本码（FolkPatch 首页「版本: xxxxx」同款）
            val v = engine.kernelPatchVersion
            if (v > 0) append(" · 版本码 $v")
            append(" · KPM 就绪 · ").append(mode.short)
            if (mode == KernelPatchMode.COMPANION) {
                append(" · 可在「安装」页刷入本应用专属内核，独立取得 Root")
            }
        }
        HuiEngine.HUI_NATIVE -> "HUI 模式 · 原生 Root 授权已确认"
        HuiEngine.HUI_ALONGSIDE -> "HUI 模式 · 同时检测到 ${manager.displayName}"
        HuiEngine.HUI_STALE -> "HUI 原生 Root 未确认 · ${engine.message}"
        HuiEngine.BORROWED -> if (manager == RootManager.UNKNOWN || manager == RootManager.NONE) {
            "兼容模式 · Root 已确认，提供者未知"
        } else {
            "兼容模式 · ${manager.displayName}"
        }
    }

    /** Invalidate synchronously; an older probe cannot republish its former environment. */
    fun invalidate() = coordinator.invalidate {
        cachedManager = null
        managerCheckedAt = 0L
        failedAttempts = 0
        markUnconfirmed(RootProbeOutcome.INCOMPLETE, "环境已变化，请重新验证 Root 状态")
    }

    /** Reading a provider never mutates the cache; only a current lease may commit it. */
    private suspend fun observeManager(): ManagerObservation {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = coordinator.read {
            cachedManager?.takeIf { now >= managerCheckedAt && now - managerCheckedAt < MANAGER_TTL_MS }
                ?.let { ManagerObservation(it, managerCheckedAt) }
        }
        if (cached != null) return cached
        val detected = rootProbeOrFallback(RootManager.UNKNOWN) { RootManagerDetector.detect(forceRefresh = true) }
        return ManagerObservation(detected, android.os.SystemClock.elapsedRealtime())
    }
}
