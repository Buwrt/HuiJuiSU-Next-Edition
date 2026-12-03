package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep loaded-module evidence separate from usable root and from an installed manager app. */
object RootEngineVerifier {

    data class EngineStatus(
        val isWorking: Boolean,
        val mode: String,
        val message: String,
        val huiSocketUp: Boolean = false,
        val huiModuleLoaded: Boolean = false,
        val suAvailable: Boolean = false,
        val kernelAlive: Boolean = false,
        val kernelVersion: Long = 0,
        val rootInProcess: Boolean = false,
        val huiRootVerified: Boolean = false,
        /** KernelPatch 内核通道：SuperKey 认证通过即在线。 */
        val kernelPatchActive: Boolean = false,
        val kernelPatchVersion: Long = 0,
        /** 完整管理器 / 辅助器 / 未认证，见 [KernelPatchMode]。 */
        val kernelPatchMode: KernelPatchMode = KernelPatchMode.OFFLINE,
        /** Incomplete output and expired deadlines do not establish that Root was revoked. */
        val observationComplete: Boolean = true
    )

    data class VerifyReport(val isActive: Boolean, val detail: String)

    suspend fun checkStatus(): EngineStatus = withContext(Dispatchers.IO) {
        if (EnvironmentPurge.isLocked()) {
            return@withContext EngineStatus(false, "LOCKED", "环境已锁定 · ${EnvironmentPurge.remainingLockText()}后解除")
        }
        val probe = HuijuiKernel.ping()
        val moduleLoaded = probe.alive || HuijuiGodLoader.isKernelRunning()
        // A legacy handshake and the parent process's UID do not prove that a
        // child shell retains usable credentials. Verify the actual command path.
        val result = RootExec.runWithTimeout("id", 2_500)
        val base = evaluateObservation(probe, moduleLoaded, result)
        // 旧状态机只认 HUI LKM / helper 通道；KernelPatch 内核经 SuperCall 原地提权时
        // usedHuiHelper=false，会被误判成「引擎未响应（残留）」。这里把 SuperCall
        // 认证结果作为一等证据带回，让刷入修补镜像并重启后能显示「工作中 (KernelPatch)」。
        val mode = KernelPatchBackend.currentMode()
        val kpActive = mode.isActive
        val kpVersion = if (kpActive) KernelPatchBackend.kernelPatchVersion() else 0L
        base.copy(
            kernelPatchActive = kpActive,
            kernelPatchVersion = kpVersion,
            kernelPatchMode = mode
        )
    }

    /** Evidence belongs to this command's chosen channel, never a later credential sample. */
    internal fun evaluateObservation(
        probe: HuijuiKernel.Probe,
        moduleLoaded: Boolean,
        result: RootExec.Result
    ): EngineStatus {
        val uid = RootIdentity.uid(result.out)
        // A successful but malformed/contradictory id response cannot establish
        // either a grant or revocation. A real failed command is a negative.
        // A missing executable is a complete negative observation: there is no
        // authorization dialog to wait for. Timeouts, truncated output and read
        // failures remain incomplete so a transient manager failure cannot revoke Root.
        val complete = (result.outputComplete || result.launchFailed) &&
            (result.code >= 0 || result.launchFailed) && (!result.ok || uid != null)
        val huiRefusal = if (result.usedHuiHelper) {
            result.huiRefusalReason ?: HuiRootBackend.refusalReason(probe)
        } else null
        val available = complete && result.ok && result.code == 0 && uid == 0 && huiRefusal == null
        val native = available && result.usedHuiHelper
        return EngineStatus(
            isWorking = available,
            mode = when {
                !complete -> "UNKNOWN"
                native -> "HUI"
                available -> "COMPAT"
                else -> "NONE"
            },
            message = when {
                !complete && result.code == -1 -> "授权检测超时，请完成授权后刷新"
                !complete -> "Root 检测未完整完成，授权状态尚未确认，请重试"
                huiRefusal != null -> huiRefusal
                native -> "${probe.explain} · HUI helper 的 Root 命令执行已确认"
                result.usedHuiHelper && result.out.contains("errno=95") ->
                    "HUI 开发后端尚不支持当前 Android 约束，未授予 Root"
                result.usedHuiHelper -> "HUI helper 未获得 Root，未切换到兼容授权来源"
                available && moduleLoaded -> "Root 命令执行成功 · HUI LKM 在线，授权来源独立检测"
                available -> "Root 命令执行成功 · HUI 原生授权通道未确认"
                moduleLoaded -> "HUI 模块在线，但当前管理器未取得 Root"
                else -> "未取得 Root 权限"
            },
            huiModuleLoaded = moduleLoaded || probe.alive,
            suAvailable = available && !result.usedInProcessRoot && !result.usedHuiHelper,
            kernelAlive = probe.alive,
            kernelVersion = probe.version,
            rootInProcess = available && result.usedInProcessRoot,
            huiRootVerified = native,
            observationComplete = complete
        )
    }

    suspend fun verifyDetailed(): VerifyReport {
        val status = checkStatus()
        return VerifyReport(status.isWorking, "${status.mode} · ${status.message}")
    }
}
