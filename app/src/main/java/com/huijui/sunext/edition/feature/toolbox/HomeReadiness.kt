package com.huijui.sunext.edition.feature.toolbox

import com.huijui.sunext.edition.core.root.*

internal enum class HomeNextStep { CHECK_ROOT, MODULES, DIAGNOSTICS, KPM }

/** Guidance uses fresh observations; a cached success is not a live guarantee. */
internal data class HomeReadiness(
    val title: String, val detail: String, val nextStep: HomeNextStep,
    val nextLabel: String, val rootReady: Boolean, val policyLabel: String,
    val moduleLabel: String, val grantedCount: Int?
)

internal fun assessHomeReadiness(
    status: HuiRootStatus, health: RootProbeHealth,
    policies: RootPolicyState, nowElapsedMs: Long
): HomeReadiness {
    val plan = RootMigrationPlan.assess(status, health, nowElapsedMs)
    val confirmed = (policies as? RootPolicyState.Confirmed)
        ?.takeIf { plan.rootCommandsReady && it.manager == plan.provider }
    val mode = KernelPatchBackend.currentMode()
    val modeTag = when (mode) {
        KernelPatchMode.MANAGER -> "管理器 · "
        KernelPatchMode.COMPANION -> "辅助器 · "
        KernelPatchMode.OFFLINE -> ""
    }
    val policyLabel = when {
        !plan.rootCommandsReady -> "先确认当前 Root"
        !plan.policyAdapterAvailable -> "授权由原管理器处理"
        confirmed != null -> "$modeTag 已核验 ${confirmed.packages.size} 项授权"
        else -> "${modeTag}进入后读取当前授权"
    }
    val moduleLabel = when {
        !plan.rootCommandsReady -> "先确认当前 Root"
        ModuleInstallBackend.forManager(plan.provider) != null -> "按当前后端读取与管理"
        plan.provider in setOf(RootManager.HUIJUI, RootManager.HUIJUI_ULTRA) -> "HUI 安装协议尚未接入"
        else -> "需先确认受支持后端"
    }
    fun guidance(title: String, detail: String, next: HomeNextStep, label: String) = HomeReadiness(
        title, detail, next, label, plan.rootCommandsReady, policyLabel, moduleLabel, confirmed?.packages?.size
    )
    return when {
        health.outcome == RootProbeOutcome.CHECKING -> guidance("正在核验当前权限", "如出现授权弹窗，请在原管理器中确认。要取得内核级 Root，请直接修补 boot / init_boot 后刷回。", HomeNextStep.CHECK_ROOT, "去修补 / 安装")
        status is HuiRootStatus.Locked -> guidance("先处理授权环境限制", health.detail, HomeNextStep.DIAGNOSTICS, "打开本地诊断")
        status is HuiRootStatus.Working && health.isVerified && !plan.rootCommandsReady -> guidance("上次检查已过期", "旧的成功记录不能证明当前仍可执行 Root 命令。要切换为内核级 Root，请修补 boot / init_boot 后刷回。", HomeNextStep.CHECK_ROOT, "去修补 / 安装")
        // 完整 Root 管理器：内核是自己的，身份与能力都独占
        status is HuiRootStatus.Working && health.isVerified && mode == KernelPatchMode.MANAGER ->
            guidance(
                "Root 管理器已就绪",
                "当前内核由本应用修补并刷入，专属密钥已隔离。超级用户授权、KPM 内核模块、内核级 Root 全部由本应用自己提供；APatch / FolkPatch 认证不过这份镜像。",
                HomeNextStep.KPM, "管理内核模块"
            )
        // 外部内核：能力全部开放，但必须如实标注为辅助器，不能伪装成独立 Root 管理器
        status is HuiRootStatus.Working && health.isVerified && mode == KernelPatchMode.COMPANION ->
            guidance(
                "外部内核在线 · 当前为辅助器形态",
                "Root 由 APatch / FolkPatch 修补的外部 KernelPatch 内核提供；本应用可读写 su 名单与管理 KPM，但授权名单与其同域。点下方按钮进「安装」页用本应用重新修补并刷入 boot：自动备份、写后校验、重启后自动验收身份，即可成为独立的内核级 Root 管理器。",
                HomeNextStep.CHECK_ROOT, "去修补 / 安装"
            )
        !plan.rootCommandsReady -> guidance("尚未取得内核级 Root", "点下方按钮进入 KernelPatch 修补/安装：选原厂 boot 或 init_boot，导出后刷回重启即可获得 Root。外观备份与本地诊断无需 Root。", HomeNextStep.CHECK_ROOT, "去修补 / 安装")
        ModuleInstallBackend.forManager(plan.provider) == null -> guidance("Root 可用，后端能力需确认", "命令权限已确认；模块与其他应用授权需按实际后端能力处理。如需改为内核级 Root，请修补启动镜像。", HomeNextStep.CHECK_ROOT, "去修补 / 安装")
        else -> guidance("可以开始日常管理", "最近检查已确认 ${plan.providerName} 的 Root 命令通道。模块操作仍会独立核对实际执行结果。", HomeNextStep.MODULES, "查看当前模块")
    }
}
