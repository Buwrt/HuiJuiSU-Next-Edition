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

    fun currentKey(): String? = SuperKeyVault.get()

    /** 内核通道是否在线：库已加载 + 密钥有效 + SuperCall HELLO 回显正确。 */
    fun isReady(): Boolean {
        if (!KernelPatchNatives.available) return false
        val key = currentKey() ?: return false
        return KernelPatchNatives.ready(key)
    }

    /**
     * 把当前应用线程切换为 root 身份。
     * RootExec.ensureRoot() 通过这里判定，后续 fork 出的 sh 子进程继承该凭据。
     */
    fun escalateInProcess(): Boolean {
        if (!KernelPatchNatives.available) return false
        val key = currentKey() ?: return false
        if (!KernelPatchNatives.ready(key)) return false
        return KernelPatchNatives.su(key, 0, SCONTEXT) == 0L
    }

    fun kernelPatchVersion(): Long {
        val key = currentKey() ?: return 0
        return KernelPatchNatives.version(key)
    }

    fun suUids(): IntArray {
        val key = currentKey() ?: return intArrayOf()
        return KernelPatchNatives.suUids(key)
    }

    fun grant(uid: Int, toUid: Int = 0, scontext: String = SCONTEXT): Long {
        val key = currentKey() ?: return EINVAL
        return KernelPatchNatives.grantSu(key, uid, toUid, scontext)
    }

    fun revoke(uid: Int): Long {
        val key = currentKey() ?: return EINVAL
        return KernelPatchNatives.revokeSu(key, uid)
    }

    fun safemode(): Long {
        val key = currentKey() ?: return EINVAL
        return KernelPatchNatives.safemode(key)
    }

    // ---------- KPM：内核补丁模块 ----------

    /** 加载 .kpm 文件到内核空间；path 必须是设备上可访问的实际路径。 */
    fun loadKpm(path: String, args: String = ""): Long {
        val key = currentKey() ?: return EINVAL
        if (path.isEmpty() || !path.startsWith("/")) return EINVAL
        return KernelPatchNatives.loadKpm(key, path, args)
    }

    fun unloadKpm(name: String): Long {
        val key = currentKey() ?: return EINVAL
        if (name.isBlank()) return EINVAL
        return KernelPatchNatives.unloadKpm(key, name)
    }

    fun controlKpm(name: String, args: String): KpmControlResult {
        val key = currentKey() ?: return KpmControlResult(EINVAL, "SuperKey 未配置")
        if (name.isBlank() || args.isBlank()) return KpmControlResult(EINVAL, "参数为空")
        val (rc, msg) = KernelPatchNatives.controlKpm(key, name, args)
        return KpmControlResult(rc, msg)
    }

    fun kpmCount(): Long {
        val key = currentKey() ?: return EINVAL
        return KernelPatchNatives.kpmNums(key)
    }

    fun kpmList(): List<String> {
        val key = currentKey() ?: return emptyList()
        return KernelPatchNatives.kpmList(key)
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    fun kpmInfo(name: String): String {
        val key = currentKey() ?: return ""
        if (name.isBlank()) return ""
        return KernelPatchNatives.kpmInfo(key, name)
    }

    /** 轮换内核 SuperKey：成功后同步更新本地安全存储。 */
    fun rotateSuperKey(next: String): String? {
        val current = currentKey() ?: return "当前 SuperKey 未配置"
        SuperKeyVault.validate(next)?.let { return it }
        val rc = KernelPatchNatives.setSuperKey(current, next)
        if (rc != 0L) return "内核拒绝轮换 SuperKey（rc=$rc）"
        if (!SuperKeyVault.put(key = next)) return "内核已更新，但本地保存失败，请重新修补 boot 镜像"
        return null
    }

    fun controlFeature(name: String, state: Int): Long {
        val key = currentKey() ?: return EINVAL
        if (name.isBlank()) return EINVAL
        return KernelPatchNatives.controlFeature(key, name, state)
    }
}
