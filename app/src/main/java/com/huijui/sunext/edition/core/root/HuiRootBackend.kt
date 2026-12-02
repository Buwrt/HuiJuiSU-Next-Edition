package com.huijui.sunext.edition.core.root

/**
 * Root 命令路由。
 *
 * 血统已切换为 APatch / KernelPatch：内核级 Root 由注入 boot 内核镜像的
 * kpimg 提供。KernelPatch 就绪时，Compatibility 分支由 RootExec.ensureRoot()
 * 经 SuperCall 原地提权执行；HUI helper 与 KernelSU 桥接仅作兼容回退，
 * 不再是 Root 提供者，也不构成本项目的上游。
 *
 * Every command uses a fresh helper and a fresh kernel policy check. No grant is cached.
 */
internal object HuiRootBackend {

    /** KernelPatch 主通道是否在线，供状态层与迁移检查读取。 */
    internal fun kernelPatchActive(): Boolean = KernelPatchBackend.isReady()

    sealed interface Route {
        data class Helper(val argv: List<String>) : Route
        data class Refused(val reason: String) : Route
        data object Compatibility : Route
    }

    internal fun choose(probe: HuijuiKernel.Probe, callerUid: Int, helperPath: String?, command: String): Route {
        val info = probe.info
        if (!probe.alive || info == null || !info.bound || !info.callerManager || info.managerUid != callerUid) {
            return Route.Compatibility
        }
        refusalReason(probe)?.let { return Route.Refused(it) }
        if (helperPath.isNullOrBlank() || !helperPath.startsWith('/')) {
            return Route.Refused("HUI Root helper 未正确安装，请重新安装完整 APK")
        }
        // The snapshot is a preflight only. A fresh helper still asks the kernel
        // on every command, including revocations after this snapshot was read.
        // Never switch to an external su after selecting this HUI identity.
        return Route.Helper(listOf(helperPath, "--exec", java.lang.Long.toUnsignedString(info.epoch),
            "--", "/system/bin/sh", "-c", command))
    }

    /** Android readiness is stricter than a loaded ioctl endpoint or Linux UID 0. */
    internal fun refusalReason(probe: HuijuiKernel.Probe): String? {
        val info = probe.info
        return when {
            !probe.alive || probe.version != (2L shl 16) || info == null || !info.bound || !info.callerManager ->
                "HUI 内核身份或管理器授权未确认"
            info.development -> "HUI 开发后端仅用于隔离 Linux 验证，尚不能提供 Android Root"
            info.androidConfinementUnsupported -> "HUI 后端尚不支持 Android 约束，未授予 Root"
            info.confinementMask != 0 -> "当前进程受 seccomp 或 no_new_privs 约束，HUI 后端尚不支持此 Android 执行路径"
            !info.selfAllowed -> "当前 HUI 管理器尚未获得本次开机的 Root 授权"
            else -> null
        }
    }

    fun route(command: String): Route = choose(HuijuiKernel.ping(), HuijuiKernel.myUid(),
        HuijuiKernel.helperPath(), command)
}
