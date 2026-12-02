package com.huijui.sunext.edition.core.root

/** HUI ABI 2 identity inspection. All probes are read-only and keep the App UID. */
object HuijuiKernel {
    const val MAGIC = 0x48554932L
    private val libLoaded: Boolean = runCatching { System.loadLibrary("hsud") }.isSuccess
    private external fun nativeSnapshot(): LongArray
    private external fun nativeHelperPath(): String?
    private external fun nativeUid(): Int
    private external fun nativeIsRoot(): Boolean

    data class BackendInfo(
        val stateFlags: Int,
        val managerUid: Int,
        val epoch: Long,
        val policyCount: Int,
        val selfAllowed: Boolean,
        val confinementMask: Int
    ) {
        val bound: Boolean get() = stateFlags and 1 != 0
        val callerManager: Boolean get() = stateFlags and 2 != 0
        val development: Boolean get() = stateFlags and 4 != 0
        val androidConfinementUnsupported: Boolean get() = stateFlags and 8 != 0
    }

    data class Probe(
        val alive: Boolean,
        val version: Long,
        val error: Long,
        val info: BackendInfo? = null
    ) {
        val explain: String
            get() = when {
                alive && info?.development == true -> "HUI 开发内核通道在线（ABI 2，仅用于隔离 Linux 验证）"
                alive && info?.androidConfinementUnsupported == true -> "HUI 内核通道在线（ABI 2，Android 约束尚不支持）"
                alive -> "HUI 内核通道在线（ABI 2）"
                error == -2L || error == -19L || error == -38L -> "HUI Root 内核通道未加载"
                error == -1L || error == -13L -> "HUI Root 内核通道访问被拒绝"
                error == -71L -> "HUI Root 内核身份或 ABI 不匹配"
                error == 0L -> "JNI 库未加载"
                else -> "HUI Root 内核通道错误 errno=$error"
            }
    }

    internal fun decodeSnapshot(values: LongArray): Probe {
        if (values.size != 9) return Probe(false, 0, -71)
        if (values[0] != 0L) return Probe(false, 0, values[0])
        if (values[1] != 2L || values[2] !in 0..15 || values[3] !in 0..Int.MAX_VALUE.toLong() ||
            values[5] !in 0..128 || values[6] != 128L || values[7] !in -1..1 || values[8] !in 0..3) {
            return Probe(false, 0, -71)
        }
        val info = BackendInfo(values[2].toInt(), values[3].toInt(), values[4],
            values[5].toInt(), values[7] == 1L, values[8].toInt())
        if (info.bound && (info.managerUid < 10000 || info.epoch == 0L) ||
            !info.bound && (info.callerManager || info.epoch != 0L || info.managerUid != 0 || info.policyCount != 0) ||
            info.callerManager && values[7] < 0 ||
            !info.callerManager && values[7] != -1L ||
            info.selfAllowed && info.policyCount == 0) return Probe(false, 0, -71)
        return Probe(true, 2L shl 16, 0, info)
    }

    fun ping(): Probe {
        if (!libLoaded) return Probe(false, 0, 0)
        return runCatching { decodeSnapshot(nativeSnapshot()) }.getOrDefault(Probe(false, 0, -71))
    }
    fun isAlive(): Boolean = ping().alive
    fun version(): Long = ping().version
    /** App credential mutation and unverified self-bootstrap are deliberately unsupported. */
    fun escalate(): Int = -95
    fun bindSelfAsManager(): Int = -95
    fun myUid(): Int = if (libLoaded) runCatching { nativeUid() }.getOrDefault(-1) else -1
    fun isRootNow(): Boolean = libLoaded && runCatching { nativeIsRoot() }.getOrDefault(false)
    internal fun helperPath(): String? = if (libLoaded) runCatching { nativeHelperPath() }.getOrNull() else null
}
