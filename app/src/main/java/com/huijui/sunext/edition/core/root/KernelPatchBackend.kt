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

    /** 当前生效的密钥是否属于本应用专属内核。null = 未认证。 */
    fun isManagedKernel(): Boolean = KernelPatchIdentity.isDerived(resolveKey())

    /** 内核通道是否在线：库已加载 + 密钥有效 + SuperCall HELLO 回显正确。 */
    fun isReady(): Boolean = resolveKey() != null

    /**
     * 把当前应用线程切换为 root 身份。
     * RootExec.ensureRoot() 通过这里判定，后续 fork 出的 sh 子进程继承该凭据。
     */
    fun escalateInProcess(): Boolean {
        if (!KernelPatchNatives.available) return false
        val key = resolveKey() ?: return false
        if (!KernelPatchNatives.ready(key)) return false
        return KernelPatchNatives.su(key, 0, SCONTEXT) == 0L
    }

    fun kernelPatchVersion(): Long {
        val key = resolveKey() ?: return 0
        return KernelPatchNatives.version(key)
    }

    fun suUids(): IntArray {
        val key = resolveKey() ?: return intArrayOf()
        return KernelPatchNatives.suUids(key)
    }

    fun grant(uid: Int, toUid: Int = 0, scontext: String = SCONTEXT): Long {
        val key = resolveKey() ?: return EINVAL
        return KernelPatchNatives.grantSu(key, uid, toUid, scontext)
    }

    fun revoke(uid: Int): Long {
        val key = resolveKey() ?: return EINVAL
        return KernelPatchNatives.revokeSu(key, uid)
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
        return KernelPatchNatives.loadKpm(key, path, args)
    }

    fun unloadKpm(name: String): Long {
        val key = resolveKey() ?: return EINVAL
        if (name.isBlank()) return EINVAL
        return KernelPatchNatives.unloadKpm(key, name)
    }

    fun controlKpm(name: String, args: String): KpmControlResult {
        val key = resolveKey() ?: return KpmControlResult(EINVAL, "SuperKey 未配置")
        if (name.isBlank() || args.isBlank()) return KpmControlResult(EINVAL, "参数为空")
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
}
