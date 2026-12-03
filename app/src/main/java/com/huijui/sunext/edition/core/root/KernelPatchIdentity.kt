package com.huijui.sunext.edition.core.root

import java.security.MessageDigest

/**
 * KernelPatch 管理域隔离。
 *
 * 一台设备同一时刻只有一个 boot 分区，物理上只能刷一份镜像；内核里的
 * SuperCall 也只认一个 SuperKey。所以「APatch / FolkPatch / HuiJuiSU 不共用
 * 同一份修补后的 boot」在物理上做不到，能做的是**密钥域隔离**：
 *
 *   · 本应用修补镜像时，写入内核的不是用户填的主密钥，而是由主密钥派生的
 *     专属密钥（[PREFIX] + 域名摘要）。APatch / FolkPatch 不知道这个派生值，
 *     即使用默认 "su" 或用户原始密钥也认证不过 SuperCall，从而读不到内核里的
 *     su allow list，也拿不到这份镜像的 Root。
 *   · 本应用认证时先试派生值（自己补的镜像），失败再回退用户主密钥
 *     （外部 APatch / FolkPatch 修补的内核，或早期版本修补的镜像）。
 *     回退是**显式兼容**，[isManagedKernel] 会把它标注出来，不会伪装成
 *     「本应用专属内核」。
 *
 * 派生值长度 28，落在 SuperCall 的 SUPERCALL_KEY_MAX_LEN(0x40) 与
 * SuperKeyVault.validate 的 8..63 范围内，字符集仅 [A-Za-z0-9_.-]。
 */
object KernelPatchIdentity {

    const val PREFIX = "hj1."
    private const val DOMAIN = "HuiJuiSU-Next-Edition/KernelPatch/v1|"
    private const val DIGEST_LEN = 24

    /** 由用户主密钥派生出仅本应用可知、可复现的内核密钥。 */
    fun derive(userKey: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val hex = md.digest((DOMAIN + userKey).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return PREFIX + hex.take(DIGEST_LEN)
    }

    fun isDerived(key: String?): Boolean =
        key != null && key.startsWith(PREFIX) && key.length == PREFIX.length + DIGEST_LEN

    /** 供 UI 展示的短身份标签，统一取自 [KernelPatchMode]。 */
    fun describe(key: String?): String = modeOf(key).short

    /** 由命中的密钥反推运行形态；UI 优先用 KernelPatchBackend.currentMode()。 */
    fun modeOf(key: String?): KernelPatchMode = when {
        key == null -> KernelPatchMode.OFFLINE
        isDerived(key) -> KernelPatchMode.MANAGER
        else -> KernelPatchMode.COMPANION
    }
}
