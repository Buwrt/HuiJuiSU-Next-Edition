package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class RootManager(val displayName: String, val shortName: String) {
    HUIJUI_ULTRA("HuiJuiSU Ultra", "HUI-Ultra"),
    HUIJUI("HuiJuiSU Next Edition", "HUI"),
    KERNELSU_NEXT("KernelSU Next", "KSU-Next"),
    KERNELSU("KernelSU", "KSU"),
    SUKISU_ULTRA("SukiSU-Ultra", "SukiSU"),
    BAKASU("BakaSU (ReSukiSU)", "BakaSU"),
    YUKISU("YukiSU", "YukiSU"),
    KOWSU("KowSU", "KowSU"),
    RKSU("RKSU", "RKSU"),
    MKSU("MKSU", "MKSU"),
    WILDKSU("WildKSU", "WildKSU"),
    APATCH("APatch", "APatch"),
    ASTER("Aster", "Aster"),
    FOLKPATCH("FolkPatch", "FolkPatch"),
    MAGISK("Magisk", "Magisk"),
    MAGISK_WEAVEMASK("WeaveMask", "WeaveMask"),
    MAGISK_KITSUNE("Kitsune Mask", "Kitsune"),
    MAGISK_ALPHA("Magisk Alpha", "Alpha"),
    MAGISK_DELTA("Magisk Delta", "Delta"),
    SHIZUKU("Shizuku", "Shizuku"),
    UNKNOWN("未知管理器", "Unknown"),
    NONE("无 Root", "None")
}

/**
 * 管理器识别。
 *
 * 旧实现是「一次检测最多 6 次独立 su 进程」：
 *   su -c id / su -c cat /proc/modules / su -c pm list packages / su -c ps -A
 *   su -c test -d /data/adb/ksu / su -c test -d /data/adb/apd / su -c test -d /data/adb/magisk
 * 每次都是独立 ProcessBuilder + 最长 5~10s 超时，主页一进去就卡 3 秒以上。
 *
 * 现在合并成**一次** su 会话里的多行脚本，所有信息打上 @@HUI_* 分隔符一次性取回，
 * 原来的识别规则（包名 / 进程名 / 内核模块 / adb 目录）一条不丢。
 *
 * 顺带修了一个误判：旧代码把 `modules.contains("kernelsu")` 放在包名判断之前，
 * 于是 SukiSU / KernelSU-Next 这类同样加载 `kernelsu.ko` 的变种全被标成原版 KernelSU。
 * 现在的顺序是：管理器专属包名 → 专属进程 → 专属目录 → 内核模块兜底。
 */
object RootManagerDetector {

    private const val CACHE_TTL_MS = 5_000L

    private data class CachedManager(val manager: RootManager, val checkedAt: Long)
    @Volatile private var cached: CachedManager? = null
    private val mutex = Mutex()

    private val BATCH_COMMAND: String = listOf(
        "echo '@@HUI_ID'",
        "id",
        "echo '@@HUI_MOD'",
        "cat /proc/modules 2>/dev/null",
        "echo '@@HUI_PKG'",
        "pm list packages 2>/dev/null",
        "echo '@@HUI_PS'",
        "ps -A 2>/dev/null",
        "echo '@@HUI_DIR'",
        "ls -d /data/adb/ksu /data/adb/apd /data/adb/magisk /data/adb/huijui /data/adb/huijuisu 2>/dev/null",
        "echo '@@HUI_END'"
    ).joinToString("\n")

    suspend fun detect(forceRefresh: Boolean = false): RootManager = withContext(Dispatchers.IO) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!forceRefresh) {
            cached?.let { c ->
                if (now >= c.checkedAt && now - c.checkedAt < CACHE_TTL_MS) return@withContext c.manager
            }
        }
        mutex.withLock {
            val now2 = android.os.SystemClock.elapsedRealtime()
            if (!forceRefresh) {
                cached?.let { c ->
                    if (now2 >= c.checkedAt && now2 - c.checkedAt < CACHE_TTL_MS) return@withContext c.manager
                }
            }
            val result = doDetect()
            cached = CachedManager(result, android.os.SystemClock.elapsedRealtime())
            result
        }
    }

    private suspend fun doDetect(): RootManager {
        // 主通道：只有 MANAGER（内核由本应用修补并刷入、命中 hj1.* 专属密钥）
        // 才能认定为本管理器。COMPANION 是借 APatch / FolkPatch 的内核运行，
        // 必须继续按证据分类，绝不把「SuperCall 认证通过」等同于「Root 由本应用提供」。
        val mode = KernelPatchBackend.currentMode()
        if (mode == KernelPatchMode.MANAGER) return RootManager.HUIJUI
        if (mode == KernelPatchMode.COMPANION) {
            val detected = classify(snapshot())
            return if (detected == RootManager.HUIJUI) RootManager.UNKNOWN else detected
        }
        // 兼容回退：HUI LKM 历史通道，非上游、非 Root 提供者。
        val probe = HuijuiKernel.ping()
        if (probe.alive && probe.info?.callerManager == true && probe.info.bound) {
            val command = RootExec.runWithTimeout("id", 2_500L)
            if (RootEngineVerifier.evaluateObservation(probe, true, command).huiRootVerified) {
                return RootManager.HUIJUI
            }
        }
        return classify(snapshot())
    }

    /** Installed APKs refine an evidenced backend; they cannot establish who provides root. */
    internal fun classify(sections: Map<String, String>): RootManager {
        if (RootIdentity.uid(sections["ID"].orEmpty()) != 0) {
            return RootManager.UNKNOWN
        }
        val packages = sections["PKG"].orEmpty().lineSequence()
            .map { it.trim().removePrefix("package:") }.toSet()
        val modules = sections["MOD"].orEmpty().lineSequence()
            .map { it.trim().substringBefore(' ') }.toSet()
        val processes = sections["PS"].orEmpty().lineSequence()
            .mapNotNull { it.trim().split(Regex("\\s+")).lastOrNull()?.substringAfterLast('/') }.toSet()

        // KernelSU / SukiSU 仅作为「设备上是否存在其它管理器」的兼容参考，
        // 不是本项目上游，也不是 Root 提供者。主通道见 KernelPatchBackend。
        val kernelSu = modules.any { it in setOf("kernelsu", "sukisu", "ksu") } ||
            processes.any { it in setOf("ksud", "ksunextd", "sukisud") }
        val magisk = "magiskd" in processes
        val apatch = modules.any { it in setOf("apatch", "kpatch") } || "apd" in processes
        // Mixed runtime providers must not route writes to an arbitrary installed manager.
        if (listOf(kernelSu, magisk, apatch).count { it } > 1) return RootManager.UNKNOWN
        val evidence = when {
            kernelSu -> "ksu"
            magisk -> "magisk"
            apatch -> "apatch"
            // A leftover directory does not prove which backend currently provides Root.
            else -> null
        }
        fun variant(base: RootManager, variants: Map<String, RootManager>): RootManager =
            variants.filterKeys { it in packages }.values.distinct().singleOrNull() ?: base
        return when (evidence) {
            "ksu" -> variant(RootManager.KERNELSU, mapOf(
                "com.rifsxd.ksunext" to RootManager.KERNELSU_NEXT,
                "com.sukisu.ultra" to RootManager.SUKISU_ULTRA,
                "com.bakasu.ksu" to RootManager.BAKASU,
                "com.rifsxd.yukisu" to RootManager.YUKISU,
                "com.kow.kowsu" to RootManager.KOWSU,
                "com.rksu" to RootManager.RKSU,
                "io.github.rksu" to RootManager.RKSU,
                "com.mksu" to RootManager.MKSU,
                "com.wildkernels" to RootManager.WILDKSU,
                "com.wildksu" to RootManager.WILDKSU
            ))
            "apatch" -> variant(RootManager.APATCH, mapOf(
                "com.aster" to RootManager.ASTER, "com.folkpatch" to RootManager.FOLKPATCH
            ))
            "magisk" -> variant(RootManager.MAGISK, mapOf(
                "io.github.huskydg.magisk" to RootManager.MAGISK_KITSUNE,
                "com.weavemask" to RootManager.MAGISK_WEAVEMASK,
                "io.github.vvb2060.magisk" to RootManager.MAGISK_DELTA,
                "com.topjohnwu.magisk.delta" to RootManager.MAGISK_DELTA,
                "com.topjohnwu.magisk.alpha" to RootManager.MAGISK_ALPHA
            ))
            else -> RootManager.UNKNOWN
        }
    }

    /** 一次会话取回全部指纹；执行失败返回空 Map，但不吞协程取消。 */
    private suspend fun snapshot(): Map<String, String> {
        val result = rootProbeOrFallback<HuijuiShell.CommandResult?>(null) {
            HuijuiShell.exec(BATCH_COMMAND, useCache = false, timeoutMs = 6_000L)
        } ?: return emptyMap()

        if (!result.isSuccess || result.out.isEmpty()) return emptyMap()

        val sections = HashMap<String, StringBuilder>()
        var current: String? = null
        for (line in result.out) {
            if (line.startsWith("@@HUI_")) {
                current = line.removePrefix("@@HUI_").trim()
                sections[current] = StringBuilder()
            } else {
                current?.let { sections.getOrPut(it) { StringBuilder() }.append(line).append('\n') }
            }
        }
        return sections.mapValues { it.value.toString() }
    }
}
