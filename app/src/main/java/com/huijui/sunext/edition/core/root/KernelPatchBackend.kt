package com.huijui.sunext.edition.core.root

/**
 * HuiJuiSU Next Edition 的 Root 内核主通道。
 *
 * 上游血统：bmax121/APatch → KernelPatch。
 * Root 由注入到 boot 内核镜像的 kpimg 提供，经 SuperCall(syscall 45) +
 * 用户 SuperKey 认证；KPM（内核补丁模块）通过 0x1020~0x1032 命令族管理。
 *
 * 与旧的 HUI LKM / KSU 桥接的区别：
 *  · 不需要设备内核源码、不需要编译 .ko、不修改 ramdisk、不注入 init；
 *  · 用户只需刷回修补后的 boot（或少数设备的 init_boot）即可获得 root；
 *  · 提权方式是「应用线程原地切换 cred」，不依赖外部 su 二进制。
 */
internal object KernelPatchBackend {

    const val SCONTEXT = "u:r:magisk:s0"
    private const val EINVAL = -22L

    data class KpmControlResult(val rc: Long, val outMsg: String)

    /**
     * 解析当前内核实际接受的 SuperKey。
     *
     * 顺序很重要：先试本应用专属派生值（自己修补的镜像），失败才回退用户主密钥
     * （外部 APatch / FolkPatch 修补的内核，或早期版本产物）。派生值由
     * [KernelPatchIdentity] 生成，其他管理器无从得知，因此本应用修补的 boot
     * 不会被它们认证、也不会与它们共用同一份内核授权名单。
     */
    fun resolveKey(): String? {
        if (!KernelPatchNatives.available) return null
        val user = SuperKeyVault.get() ?: return null
        val candidates = listOf(KernelPatchIdentity.derive(user), user)
        return candidates.firstOrNull { KernelPatchNatives.ready(it) }
    }

    /**
     * 当前运行形态：完整 Root 管理器 / 辅助器 / 未认证。
     * 这是全项目唯一的身份判定入口，UI 文案与状态机都必须读它，
     * 不允许各自靠「检测到哪个管理器 App」去猜。
     */
    fun currentMode(): KernelPatchMode {
        val key = resolveKey() ?: return KernelPatchMode.OFFLINE
        return if (KernelPatchIdentity.isDerived(key)) KernelPatchMode.MANAGER
        else KernelPatchMode.COMPANION
    }

    /** 兼容旧调用：是否为专属内核（完整管理器形态）。 */
    fun isManagedKernel(): Boolean = currentMode().isManager

    /** 内核通道是否在线：库已加载 + 密钥有效 + SuperCall HELLO 回显正确。 */
    fun isReady(): Boolean = resolveKey() != null

    /** 少数内核使用不同的 allow scontext，写命令提权时做兼容回退。 */
    private val WRITE_SCONTEXT_FALLBACKS = listOf("u:r:kp:s0", "u:r:kernel:s0")

    /**
     * 把**当前线程**原地切成 root（cred 切换），返回 sc_su 的 rc。
     *
     * 关键：内核对「写」类 SuperCall（SU_GRANT_UID / SU_REVOKE_UID / KPM_LOAD…）
     * 要求调用线程自身已经具备 root 身份。HELLO 认证通过只证明 SuperKey 正确；
     * 读命令（SU_NUMS / SU_LIST）普通 app 线程也能跑，但写命令会返回
     * -EPERM(-1)。RootExec 在别的线程提过权不算数——cred 是 per-thread 的。
     * APatch 官方在 grant/revoke 之前同样先切 root，这里补齐这一环。
     */
    private fun escalateForWrite(key: String): Long {
        var rc = KernelPatchNatives.su(key, 0, SCONTEXT)
        if (rc == 0L) return 0L
        for (ctx in WRITE_SCONTEXT_FALLBACKS) {
            rc = KernelPatchNatives.su(key, 0, ctx)
            if (rc == 0L) return 0L
        }
        return rc
    }

    /**
     * 把当前应用线程切换为 root 身份。
     * RootExec.ensureRoot() 通过这里判定，后续 fork 出的 sh 子进程继承该凭据。
     */
    fun escalateInProcess(): Boolean {
        if (!KernelPatchNatives.available) return false
        val key = resolveKey() ?: return false
        return escalateForWrite(key) == 0L
    }

    fun kernelPatchVersion(): Long {
        val key = resolveKey() ?: return 0
        return KernelPatchNatives.version(key)
    }

    fun suUids(): IntArray {
        val key = resolveKey() ?: return intArrayOf()
        // 多数内核读命令不要求 root，但统一提权可避开少数实现的差异
        escalateForWrite(key)
        return KernelPatchNatives.suUids(key)
    }

    /**
     * 供错误提示使用：把通道的真实能力打出来。
     * 以前失败时一律提示「确认 SuperKey 与刷入 boot 时用的完全一致」是误导——
     * 能走到写命令就说明 HELLO 已认证通过，密钥是对的。
     */
    fun diagnostic(): String {
        val key = resolveKey() ?: return "SuperCall 未认证（SuperKey 未配置或不匹配）"
        val mode = currentMode()
        val ver = KernelPatchNatives.version(key)
        // 旧实现在诊断线程里单独提权再读名单，rc=0 只证明「诊断线程」提权成功，
        // 不能代表写命令所在线程；现在统一用同线程探针报告真实身份。
        return "${mode.label}（${mode.short}） · 版本 $ver · ${writeProbe()}"
    }

    /** 最近一次原子写的真实线程身份，供失败提示使用，不再靠事后另起线程猜。 */
    @Volatile
    var lastWriteResult: KernelPatchNatives.WriteResult? = null
        private set

    /**
     * 授权写入必须在**同一个 native 调用**里完成「提权 + 写」。
     *
     * 旧实现是 escalateForWrite()（一次 JNI）→ grantSu()（另一次 JNI），
     * 两次之间要经过 Kotlin 协程的 suspend 点，cred 是 per-thread 的，
     * 写命令可能落在未提权的 app uid 上，被内核 before() 闸门拒掉。
     */
    fun grant(uid: Int, toUid: Int = 0, scontext: String = SCONTEXT): Long {
        val key = resolveKey() ?: return EINVAL
        val r = KernelPatchNatives.atomicGrant(key, uid, toUid, scontext)
        lastWriteResult = r
        return r.rc
    }

    fun revoke(uid: Int): Long {
        val key = resolveKey() ?: return EINVAL
        val r = KernelPatchNatives.atomicRevoke(key, uid)
        lastWriteResult = r
        return r.rc
    }

    /** 写通道探针：当前 native 线程身份 + 闸门可读性，用于 UI 精确排错。 */
    fun writeProbe(): String {
        val key = resolveKey() ?: return "SuperCall 未认证"
        val p = KernelPatchNatives.writeProbe(key).split('|')
        fun at(i: Int) = p.getOrNull(i).orEmpty()
        return "tid=${at(0)} · uid ${at(1)} → ${at(3)}（提权 rc=${at(2)}, sctx=${at(4)}）" +
            " · HELLO=${at(5)} · 版本 ${at(6)} · 白名单读回 ${at(7)} 项"
    }

    fun safemode(): Long {
        val key = resolveKey() ?: return EINVAL
        return KernelPatchNatives.safemode(key)
    }

    // ---------- KPM：内核补丁模块 ----------

    /** 加载 .kpm 文件到内核空间；path 必须是设备上可访问的实际路径。 */
    fun loadKpm(path: String, args: String = ""): Long {
        val key = resolveKey() ?: return EINVAL
        if (path.isEmpty() || !path.startsWith("/")) return EINVAL
        val su = escalateForWrite(key)
        if (su != 0L) return su
        return KernelPatchNatives.loadKpm(key, path, args)
    }

    fun unloadKpm(name: String): Long {
        val key = resolveKey() ?: return EINVAL
        if (name.isBlank()) return EINVAL
        val su = escalateForWrite(key)
        if (su != 0L) return su
        return KernelPatchNatives.unloadKpm(key, name)
    }

    fun controlKpm(name: String, args: String): KpmControlResult {
        val key = resolveKey() ?: return KpmControlResult(EINVAL, "SuperKey 未配置")
        if (name.isBlank() || args.isBlank()) return KpmControlResult(EINVAL, "参数为空")
        val su = escalateForWrite(key)
        if (su != 0L) return KpmControlResult(su, "内核要求 root 线程，原地提权失败（rc=$su）")
        val (rc, msg) = KernelPatchNatives.controlKpm(key, name, args)
        return KpmControlResult(rc, msg)
    }

    fun kpmCount(): Long {
        val key = resolveKey() ?: return EINVAL
        return KernelPatchNatives.kpmNums(key)
    }

    fun kpmList(): List<String> {
        val key = resolveKey() ?: return emptyList()
        return KernelPatchNatives.kpmList(key)
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun kpmInfo(name: String): String {
        val key = resolveKey() ?: return ""
        if (name.isBlank()) return ""
        return KernelPatchNatives.kpmInfo(key, name)
    }

    /**
     * 内核里的密钥是主密钥的派生值，不能直接用 sc_skey_set 轮换成本地新主密钥
     * （那样内核与本地会不匹配，SuperCall 立即失效）。统一引导走重新修补流程。
     */
    fun rotateSuperKey(next: String): String? {
        SuperKeyVault.validate(next)?.let { return it }
        return "内核密钥由主密钥派生；请在「修补 / 安装」用新 SuperKey 重新修补并刷入 boot 镜像"
    }

    fun controlFeature(name: String, state: Int): Long {
        val key = resolveKey() ?: return EINVAL
        if (name.isBlank()) return EINVAL
        return KernelPatchNatives.controlFeature(key, name, state)
    }

    // ---------- 内核级隐藏：真实内核能力，不是 App 层文案 ----------

    /** 写类命令统一先切 root 线程，否则内核回 -EPERM。 */
    private fun writeReady(key: String): Long = escalateForWrite(key)

    fun setExclude(uid: Int, exclude: Boolean): Long {
        val key = resolveKey() ?: return EINVAL
        val su = writeReady(key)
        if (su != 0L) return su
        return KernelPatchNatives.setExclude(key, uid, exclude)
    }

    fun getExclude(uid: Int): Int {
        val key = resolveKey() ?: return 0
        return KernelPatchNatives.getExclude(key, uid)
    }

    fun listExclude(): List<Int> {
        val key = resolveKey() ?: return emptyList()
        return KernelPatchNatives.listExclude(key).map { it.toInt() }
    }

    fun suPath(): String {
        val key = resolveKey() ?: return ""
        return KernelPatchNatives.suGetPath(key)
    }

    fun resetSuPath(path: String): Long {
        val key = resolveKey() ?: return EINVAL
        val su = writeReady(key)
        if (su != 0L) return su
        return KernelPatchNatives.suResetPath(key, path)
    }

    fun allAllowSctx(): String {
        val key = resolveKey() ?: return ""
        return KernelPatchNatives.getAllAllowSctx(key)
    }

    /** 传空串清空全放行上下文：收紧到只剩 su 名单授权。 */
    fun tightenSctx(sctx: String = ""): Long {
        val key = resolveKey() ?: return EINVAL
        val su = writeReady(key)
        if (su != 0L) return su
        return KernelPatchNatives.setAllAllowSctx(key, sctx)
    }
}
