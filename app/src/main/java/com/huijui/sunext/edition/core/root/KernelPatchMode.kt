package com.huijui.sunext.edition.core.root

/**
 * 本应用相对当前内核的**运行形态**，是一等状态，不能靠猜。
 *
 * 一台设备同一时刻只有一个 boot、一个 KernelPatch 内核、一份 SuperKey。
 * 所以「本应用是不是真正的 Root 管理器」取决于**当前跑的是谁修补的内核**：
 *
 *  · [MANAGER]：内核是本应用修补并刷入的（专属 hj1.* 派生密钥）。
 *    Root、应用授权、KPM 全部由本应用自己的内核提供，APatch / FolkPatch
 *    认证不过这份镜像 —— 这才是完整的 Root 管理器。
 *  · [COMPANION]：内核由 APatch / FolkPatch（或早期版本）修补，本应用用主密钥
 *    显式回退认证通过。按用户设定，**全部能力都开放**（读写 su allow list、
 *    加载 / 卸载 KPM），但界面必须全程标注「辅助器」：能力来自外部内核，
 *    可能受该内核实现限制，且授权名单与对方同域。绝不伪装成专属内核。
 *  · [OFFLINE]：SuperCall 未认证，任何内核能力都不可用。
 *
 * 判定依据只有 `KernelPatchBackend.resolveKey()` 命中的是派生值还是主密钥，
 * 与设备上装了哪个管理器 App 无关。
 */
enum class KernelPatchMode(
    /** 诊断文案用，保留「辅助器」等精确身份表述 */
    val label: String,
    val short: String,
    val banner: String,
    /** 首页 / 安装页 / 授权页对外展示用：与诊断文案一致，明确标注运行形态 */
    val publicLabel: String,
    /** 功能页来源说明：明确标注 Root 提供者与是否为本应用专属内核 */
    val publicBanner: String
) {
    MANAGER(
        label = "Root 管理器",
        short = "本管理器内核 · 专属密钥已隔离",
        banner = "Root 管理器模式 · 当前内核由本应用修补并刷入，专属密钥已隔离；" +
            "Root 授权与 KPM 均由本应用自己的内核提供，APatch / FolkPatch 无法认证这份镜像。",
        publicLabel = "内核级 Root 管理器",
        publicBanner = "当前内核由本应用修补并刷入，专属密钥已隔离；" +
            "内核级 Root、超级用户授权与 KPM 均由本应用自己的内核提供，APatch / FolkPatch 无法认证这份镜像。"
    ),

    COMPANION(
        label = "辅助器",
        short = "外部内核 · 待独立",
        banner = "辅助器模式 · 当前内核由 APatch / FolkPatch 等外部管理器修补。" +
            "应用授权与 KPM 全部能力已开放，但能力来自该内核、名单与其同域，可能受其实现限制；" +
            "要成为独立的 Root 管理器，请用本应用重新修补并刷入 boot。",
        publicLabel = "外部内核 · 辅助器",
        publicBanner = "当前由 APatch / FolkPatch 等外部内核提供 KernelPatch 能力，本应用处于辅助器形态；" +
            "超级用户授权与 KPM 全部可用，但授权名单与该内核同域。要成为独立的内核级 Root 管理器，" +
            "请在「安装」页用本应用重新修补并刷入 boot、重启后自动验收身份。"
    ),

    OFFLINE(
        label = "未认证",
        short = "SuperCall 未认证",
        banner = "SuperCall 未认证 · 请在「修补 / 安装」填入 SuperKey，" +
            "修补并 fastboot 刷入本应用的 boot 后重启，即可成为 Root 管理器。",
        publicLabel = "未认证",
        publicBanner = "SuperCall 未认证 · 请在「安装」页填 SuperKey 并完成修补安装，重启后即可取得内核级 Root。"
    );

    /** 内核通道是否在线（两个在线形态都开放全部能力）。 */
    val isActive: Boolean get() = this != OFFLINE

    /** 是否为完整的独立 Root 管理器形态。 */
    val isManager: Boolean get() = this == MANAGER
}
