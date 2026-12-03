package com.huijui.sunext.edition.core.root

/** A usable command channel is not proof that a different backend's policies were migrated. */
data class RootMigrationPlan(
    val rootCommandsReady: Boolean,
    val provider: RootManager,
    val policyAdapterAvailable: Boolean,
    val nativeCommandChannel: Boolean
) {
    val providerName: String get() = when (provider) {
        RootManager.NONE, RootManager.UNKNOWN, RootManager.SHIZUKU -> "来源未确认"
        RootManager.HUIJUI, RootManager.HUIJUI_ULTRA -> "Hypriv / HUI"
        else -> provider.displayName
    }

    val policyDetail: String get() = when {
        !rootCommandsReady -> "先确认当前应用的 Root 权限，再检查授权接口。"
        policyAdapterAvailable -> "已接入 Magisk 策略接口；每次修改仍需执行成功并回读校验。"
        nativeCommandChannel ->
            "KernelPatch SuperCall 授权接口已接入：可读写内核 su allow list，每次修改都会回读校验。" +
                when (KernelPatchBackend.currentMode()) {
                    KernelPatchMode.MANAGER -> " 当前为 Root 管理器模式（专属隔离内核）。"
                    KernelPatchMode.COMPANION -> " 当前为辅助器模式（外部内核）：全部能力仍开放，但名单与 APatch / FolkPatch 同域。"
                    KernelPatchMode.OFFLINE -> " 内核通道未认证。"
                }
        else -> "应用授权仍由原管理器处理；本应用不会把本地名单当成授权成功。"
    }

    fun report(probeDetail: String): String = listOf(
        "Hypriv 迁移检查（最近一次观察，不是持续在线证明）",
        "Root 命令：${if (rootCommandsReady) "已确认" else "未确认"}",
        "提供者：$providerName",
        "观察结果：$probeDetail",
        "授权接口：$policyDetail",
        "此检查没有迁移授权、替换内核、卸载原管理器或更改模块。",
        "切换前请备份对应原始启动镜像并保留原管理器安装包；后端切换需按目标方案的设备文档执行。",
        "外观配置可通过设置中的外观备份与恢复迁移；授权需由当前后端重新确认。",
        "旧 .huiark 包不能用于已验证的跨管理器恢复。"
    ).joinToString("\n")

    companion object {
        const val FRESHNESS_MS = 30_000L

        fun assess(status: HuiRootStatus, health: RootProbeHealth, nowElapsedMs: Long): RootMigrationPlan {
            val checkedAt = health.checkedAtElapsedMs
            val fresh = checkedAt != null && nowElapsedMs >= checkedAt && nowElapsedMs - checkedAt <= FRESHNESS_MS
            val working = (status as? HuiRootStatus.Working)?.takeIf { health.isVerified && fresh }
            val provider = working?.manager ?: RootManager.UNKNOWN
            return RootMigrationPlan(
                rootCommandsReady = working != null,
                provider = provider,
                policyAdapterAvailable = working != null && HuijuiDeviceBridge.supportsPolicyManagement(provider),
                nativeCommandChannel = working?.engine in setOf(
                    HuiEngine.KERNEL_PATCH, HuiEngine.KERNEL_PATCH_COMPANION,
                    HuiEngine.HUI_NATIVE, HuiEngine.HUI_ALONGSIDE
                )
            )
        }
    }
}
