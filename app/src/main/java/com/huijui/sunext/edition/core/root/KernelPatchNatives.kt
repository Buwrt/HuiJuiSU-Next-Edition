package com.huijui.sunext.edition.core.root

/**
 * KernelPatch / APatch 内核级 Root 通道的 JNI 声明。
 *
 * native 实现位于 app/src/main/cpp/huijui_kp_bridge.cpp，协议头位于
 * core/root/uapi/。所有调用都必须携带由用户设置的 SuperKey，
 * 不存在任何默认密钥或空密钥回退。
 */
internal object KernelPatchNatives {

    private val loaded: Boolean = runCatching { System.loadLibrary("huijui_kp") }.isSuccess

    val available: Boolean get() = loaded

    private external fun nativeReady(superKey: String): Boolean
    private external fun nativeKernelPatchVersion(superKey: String): Long
    private external fun nativeSu(superKey: String, toUid: Int, scontext: String): Long
    private external fun nativeGrantSu(superKey: String, uid: Int, toUid: Int, scontext: String): Long
    private external fun nativeRevokeSu(superKey: String, uid: Int): Long
    private external fun nativeSuUids(superKey: String): IntArray
    private external fun nativeLoadKpm(superKey: String, path: String, args: String): Long
    private external fun nativeUnloadKpm(superKey: String, name: String): Long
    private external fun nativeControlKpm(superKey: String, name: String, args: String): String
    private external fun nativeKpmNums(superKey: String): Long
    private external fun nativeKpmList(superKey: String): String
    private external fun nativeKpmInfo(superKey: String, name: String): String
    private external fun nativeSetSuperKey(superKey: String, next: String): Long
    private external fun nativeSuGetSafemode(superKey: String): Long
    private external fun nativeControlFeature(superKey: String, name: String, state: Int): Long
    private external fun nativeSetExclude(superKey: String, uid: Int, exclude: Int): Long
    private external fun nativeGetExclude(superKey: String, uid: Int): Int
    private external fun nativeListExclude(superKey: String): LongArray
    private external fun nativeSuGetPath(superKey: String): String
    private external fun nativeSuResetPath(superKey: String, path: String): Long
    private external fun nativeGetAllAllowSctx(superKey: String): String
    private external fun nativeSetAllAllowSctx(superKey: String, sctx: String): Long
    private external fun nativeAtomicGrant(superKey: String, uid: Int, toUid: Int, scontext: String): String
    private external fun nativeAtomicRevoke(superKey: String, uid: Int): String
    private external fun nativeWriteProbe(superKey: String): String

    fun ready(superKey: String): Boolean =
        loaded && runCatching { nativeReady(superKey) }.getOrDefault(false)

    fun version(superKey: String): Long =
        if (loaded) runCatching { nativeKernelPatchVersion(superKey) }.getOrDefault(0) else 0

    fun su(superKey: String, toUid: Int, scontext: String): Long =
        if (loaded) runCatching { nativeSu(superKey, toUid, scontext) }.getOrDefault(-22) else -22

    fun grantSu(superKey: String, uid: Int, toUid: Int, scontext: String): Long =
        if (loaded) runCatching { nativeGrantSu(superKey, uid, toUid, scontext) }.getOrDefault(-22) else -22

    fun revokeSu(superKey: String, uid: Int): Long =
        if (loaded) runCatching { nativeRevokeSu(superKey, uid) }.getOrDefault(-22) else -22

    fun suUids(superKey: String): IntArray =
        if (loaded) runCatching { nativeSuUids(superKey) }.getOrDefault(intArrayOf()) else intArrayOf()

    /** 加载 .kpm 内核补丁模块（inline-hook / syscall-table-hook） */
    fun loadKpm(superKey: String, path: String, args: String): Long =
        if (loaded) runCatching { nativeLoadKpm(superKey, path, args) }.getOrDefault(-22) else -22

    fun unloadKpm(superKey: String, name: String): Long =
        if (loaded) runCatching { nativeUnloadKpm(superKey, name) }.getOrDefault(-22) else -22

    /** native 侧返回 "<rc>|<内核回显>"，此处解析，避免 control 被执行两次 */
    fun controlKpm(superKey: String, name: String, args: String): Pair<Long, String> {
        if (!loaded) return -22L to ""
        val raw = runCatching { nativeControlKpm(superKey, name, args) }.getOrDefault("-22|")
        val sep = raw.indexOf('|')
        if (sep < 0) return -22L to raw
        val rc = raw.substring(0, sep).toLongOrNull() ?: -22L
        return rc to raw.substring(sep + 1)
    }

    fun kpmNums(superKey: String): Long =
        if (loaded) runCatching { nativeKpmNums(superKey) }.getOrDefault(-22) else -22

    fun kpmList(superKey: String): String =
        if (loaded) runCatching { nativeKpmList(superKey) }.getOrDefault("") else ""

    fun kpmInfo(superKey: String, name: String): String =
        if (loaded) runCatching { nativeKpmInfo(superKey, name) }.getOrDefault("") else ""

    fun setSuperKey(superKey: String, next: String): Long =
        if (loaded) runCatching { nativeSetSuperKey(superKey, next) }.getOrDefault(-22) else -22

    fun safemode(superKey: String): Long =
        if (loaded) runCatching { nativeSuGetSafemode(superKey) }.getOrDefault(-22) else -22

    fun controlFeature(superKey: String, name: String, state: Int): Long =
        if (loaded) runCatching { nativeControlFeature(superKey, name, state) }.getOrDefault(-22) else -22

    // ---------- 内核级隐藏 ----------
    fun setExclude(superKey: String, uid: Int, exclude: Boolean): Long =
        if (loaded) runCatching { nativeSetExclude(superKey, uid, if (exclude) 1 else 0) }.getOrDefault(-22) else -22

    fun getExclude(superKey: String, uid: Int): Int =
        if (loaded) runCatching { nativeGetExclude(superKey, uid) }.getOrDefault(0) else 0

    fun listExclude(superKey: String): LongArray =
        if (loaded) runCatching { nativeListExclude(superKey) }.getOrDefault(longArrayOf()) else longArrayOf()

    fun suGetPath(superKey: String): String =
        if (loaded) runCatching { nativeSuGetPath(superKey) }.getOrDefault("") else ""

    fun suResetPath(superKey: String, path: String): Long =
        if (loaded) runCatching { nativeSuResetPath(superKey, path) }.getOrDefault(-22) else -22

    fun getAllAllowSctx(superKey: String): String =
        if (loaded) runCatching { nativeGetAllAllowSctx(superKey) }.getOrDefault("") else ""

    fun setAllAllowSctx(superKey: String, sctx: String): Long =
        if (loaded) runCatching { nativeSetAllAllowSctx(superKey, sctx) }.getOrDefault(-22) else -22

    // ---------- 原子写通道：提权与写命令在同一个 native 调用、同一个 OS 线程 ----------

    /** 解析 "rc|uid_before|su_rc|uid_after|ctx"。 */
    fun parseWriteResult(raw: String): WriteResult {
        val p = raw.split('|')
        fun at(i: Int, d: Long) = p.getOrNull(i)?.toLongOrNull() ?: d
        return WriteResult(
            rc = at(0, -22),
            uidBefore = at(1, -1),
            suRc = at(2, -1),
            uidAfter = at(3, -1),
            scontext = p.getOrNull(4).orEmpty(),
            raw = raw
        )
    }

    data class WriteResult(
        val rc: Long,
        val uidBefore: Long,
        val suRc: Long,
        val uidAfter: Long,
        val scontext: String,
        val raw: String
    ) {
        /** 提权是否真的把当前线程变成了 root（不看返回码，看 getuid 自检）。 */
        val credSwitched: Boolean get() = uidAfter == 0L
        val diagnosis: String
            get() = "线程 uid $uidBefore → $uidAfter（提权 rc=$suRc, sctx=$scontext）· 写入 rc=$rc"
    }

    fun atomicGrant(superKey: String, uid: Int, toUid: Int, scontext: String): WriteResult =
        if (loaded) parseWriteResult(
            runCatching { nativeAtomicGrant(superKey, uid, toUid, scontext) }
                .getOrDefault("-22|-1|-1|-1|jni-unavailable")
        ) else parseWriteResult("-22|-1|-1|-1|lib-not-loaded")

    fun atomicRevoke(superKey: String, uid: Int): WriteResult =
        if (loaded) parseWriteResult(
            runCatching { nativeAtomicRevoke(superKey, uid) }
                .getOrDefault("-22|-1|-1|-1|jni-unavailable")
        ) else parseWriteResult("-22|-1|-1|-1|lib-not-loaded")

    /** 不改内核状态，只报告当前 native 写线程的身份与闸门可读性。 */
    fun writeProbe(superKey: String): String =
        if (loaded) runCatching { nativeWriteProbe(superKey) }.getOrDefault("0|0|-1|0|probe-failed|0|0|0")
        else "0|0|-1|0|lib-not-loaded|0|0|0"
}
