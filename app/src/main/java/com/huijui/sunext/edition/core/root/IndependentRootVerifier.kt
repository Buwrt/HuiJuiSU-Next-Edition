package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「真正独立的内核级 Root 管理器」的运行时验收，只认真实证据，不认文案。
 *
 * 用户要的完整闭环是：用本应用修补 boot → 刷入 → 重启 → 提取到 root，
 * 且这条链上不再依赖 Magisk / APatch / FolkPatch。这里把它拆成三级：
 *
 *  · L1 运行独立：当前内核由本应用刷入（专属 hj1.* 密钥命中 MANAGER），
 *    SuperCall 在线、`id` 实测 uid=0、内核 su 名单可读、内核 su 路径已配置。
 *    **L1 达成即满足「用户修补刷入后能独立取到 Root」**，APatch / FolkPatch
 *    认证不过这份镜像。
 *  · L2 系统层独立：`/system/bin/su` 兼容入口与 APM 系统模块由自有守护进程提供。
 *    当前 [SYSTEM_LAYER_OWNED] 为 false：libapd.so 由 CI 从 APatch 官方 Release
 *    APK 提取，`/data/adb/apd` 与 `/data/adb/ap/` 是设备级共享路径，三方互相覆盖，
 *    无法像内核那样靠专属密钥隔离。见 docs/SYSTEM_PATCH.md。
 *  · L3 内核实现自主：kpimg 由本仓库自研编译，而非 KernelPatch 0.13.9 预编译二进制。
 *
 * 本类**绝不伪造成功**：只做只读探测（`id`、版本、名单、路径、摘要比对），
 * 不写 su 名单、不加载 KPM、不改动任何分区；写类验收留给用户手动执行。
 * 也不会因为「系统补丁已安装」就把 L2 记成达成 —— 那是上游的二进制。
 */
object IndependentRootVerifier {

    /**
     * 系统补丁层是否为自有产物。改这里之前必须同时满足：
     *  1) apd / magiskpolicy / resetprop / busybox 由本仓库源码编译；
     *  2) 落盘路径改为本应用专属目录，不再与 /data/adb/apd 共享；
     *  3) 第三方 su 请求经内核 su allow list 授权，不能裸提权。
     * 三者未全部达成前保持 false，否则就是重演 FolkPatch 默认密钥那类提权漏洞。
     */
    const val SYSTEM_LAYER_OWNED = false

    /** kpimg 是否为本仓库自研编译。当前来自 bmax121/KernelPatch Release 0.13.9。 */
    const val KERNEL_IMPLEMENTATION_OWNED = false

    enum class Verdict {
        /** L1 达成：内核与 Root 完全自有 */
        KERNEL_MANAGER,
        /** 专属内核已认证，但没证明能取到 Root */
        ROOT_NOT_PROVEN,
        /** 借外部内核运行（辅助器） */
        EXTERNAL_KERNEL,
        /** SuperCall 未认证 */
        OFFLINE
    }

    /** 可单测的纯证据结构，不持有任何 Android 对象。 */
    data class Evidence(
        val mode: KernelPatchMode,
        val kernelPatchVersion: Long,
        val uid: Int?,
        val commandOk: Boolean,
        val suListReadable: Boolean,
        val kernelSuPath: String,
        val systemPatchInstalled: Boolean,
        val systemLayerOwned: Boolean = SYSTEM_LAYER_OWNED,
        val kernelImplementationOwned: Boolean = KERNEL_IMPLEMENTATION_OWNED
    )

    data class Report(
        val verdict: Verdict,
        val headline: String,
        val detail: String,
        /** L1 未达成的具体原因；为空表示 L1 已达成 */
        val blockers: List<String>,
        /** L2 / L3 缺口，不影响 L1 结论 */
        val higherLevelGaps: List<String>,
        val level1: Boolean,
        val level2: Boolean,
        val level3: Boolean
    )

    private val SYSTEM_GAP =
        "L2 未达成：/system/bin/su 与 APM 由 APatch 官方 libapd.so 提供，" +
            "/data/adb/apd 为设备级共享路径，APatch / FolkPatch 点安装会互相覆盖；" +
            "需自编译 apd 并改为专属路径。"
    private val KERNEL_GAP =
        "L3 未达成：kpimg 是 KernelPatch 0.13.9 上游预编译二进制，" +
            "本项目只做了 SuperKey 派生与 JNI 封装；需 fork 内核源码自行编译。"

    /** 纯判定，供 JVM 单测锁定；不接触设备。 */
    fun classify(e: Evidence): Report {
        val gaps = mutableListOf<String>()
        if (!e.systemLayerOwned) gaps += SYSTEM_GAP
        if (!e.kernelImplementationOwned) gaps += KERNEL_GAP

        when (e.mode) {
            KernelPatchMode.OFFLINE -> return Report(
                Verdict.OFFLINE,
                "SuperCall 未认证 · 尚未取得内核级 Root",
                "当前跑的是原厂内核或 SuperKey 不匹配。请用本应用修补并刷入 boot、重启后重新验收。",
                listOf("SuperCall 未认证：先在「修补 / 安装」对齐 SuperKey 并完成刷入重启"),
                gaps, level1 = false, level2 = e.systemLayerOwned, level3 = e.kernelImplementationOwned
            )
            KernelPatchMode.COMPANION -> return Report(
                Verdict.EXTERNAL_KERNEL,
                "外部内核 · 辅助器形态（非独立 Root 管理器）",
                "当前 Root 由 APatch / FolkPatch 修补的内核提供，本应用只是借主密钥回退认证。" +
                    "能力可用但名单与对方同域；要独立必须用本应用重新修补并刷入 boot。",
                listOf("当前内核不是本应用刷入的： resolveKey() 回退到了用户主密钥"),
                gaps, level1 = false, level2 = e.systemLayerOwned, level3 = e.kernelImplementationOwned
            )
            KernelPatchMode.MANAGER -> Unit
        }

        val blockers = mutableListOf<String>()
        if (e.kernelPatchVersion <= 0L) blockers += "内核补丁版本未回读（SuperCall HELLO 或版本码异常）"
        if (!e.commandOk || e.uid != 0) {
            val uidText = e.uid?.toString() ?: "无回显"
            blockers += "未能证明已提取到 Root：id 命令 uid=$uidText，ok=${e.commandOk}"
        }
        if (!e.suListReadable) blockers += "内核 su allow list 不可读"
        if (e.kernelSuPath.isBlank()) blockers += "内核 su 路径未配置"

        val l1 = blockers.isEmpty()
        val headline = when {
            l1 && e.systemPatchInstalled ->
                "内核级 Root 已独立生效（L1）· 系统补丁层仍与上游共享"
            l1 ->
                "内核级 Root 已独立生效（L1）· 尚未安装系统补丁，第三方 su 不可用"
            else ->
                "专属内核已认证，但尚未证明可提取 Root"
        }
        val detail = when {
            l1 && e.systemPatchInstalled ->
                "当前内核由本应用修补并刷入，hj1.* 专属密钥命中，APatch / FolkPatch 无法接管；" +
                    "id 实测 uid=0，内核 su 名单与 KPM 通道在线。系统补丁虽已安装，二进制仍来自上游。"
            l1 ->
                "当前内核由本应用修补并刷入，hj1.* 专属密钥命中，id 实测 uid=0。" +
                    "本应用自身已能独立取得 Root；若要让第三方 App 也能 su，需安装系统补丁。"
            else ->
                "内核身份已是 MANAGER，但 Root 提取未通过全部证据检查。请先看下方 blockers，" +
                    "不要仅凭首页状态判断刷机成功。"
        }
        return Report(
            if (l1) Verdict.KERNEL_MANAGER else Verdict.ROOT_NOT_PROVEN,
            headline, detail, blockers, gaps,
            level1 = l1, level2 = e.systemLayerOwned, level3 = e.kernelImplementationOwned
        )
    }

    /** 真机运行时取证。只读，不改变任何状态；失败也返回可展示的报告。 */
    suspend fun verify(context: Context): Report = withContext(Dispatchers.IO) {
        val mode = KernelPatchBackend.currentMode()
        val version = runCatching {
            if (mode.isActive) KernelPatchBackend.kernelPatchVersion() else 0L
        }.getOrDefault(0L)
        // runWithTimeout / status 都是 suspend 函数，不能放进 runCatching
        // 的非 suspend lambda；改用 try/catch 才能在 withContext 内调用。
        val idResult = try {
            RootExec.runWithTimeout("id", 2_500L)
        } catch (t: Throwable) {
            null
        }
        val uid = idResult?.let { RootIdentity.uid(it.out) }
        val commandOk = idResult?.let { it.ok && it.code == 0 && it.outputComplete } ?: false
        val suListReadable = runCatching {
            KernelPatchBackend.suUids()
            true
        }.getOrDefault(false)
        val suPath = runCatching { KernelPatchBackend.suPath() }.getOrDefault("")
        val apdInstalled = try {
            SystemPatchManager.status(context).state == SystemPatchManager.State.INSTALLED
        } catch (t: Throwable) {
            false
        }
        classify(
            Evidence(
                mode = mode,
                kernelPatchVersion = version,
                uid = uid,
                commandOk = commandOk,
                suListReadable = suListReadable,
                kernelSuPath = suPath,
                systemPatchInstalled = apdInstalled
            )
        )
    }
}
