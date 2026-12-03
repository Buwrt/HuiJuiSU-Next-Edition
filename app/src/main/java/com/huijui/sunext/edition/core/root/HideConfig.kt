package com.huijui.sunext.edition.core.root

import android.content.Context

/**
 * 隐藏名单与清理项配置的本地持久化。
 *
 * 「隐藏名单」语义有两层，本版本已同时具备：
 *  · App 层：定向痕迹收敛（清检测缓存、写入下发名单供可选 KPM 消费）；
 *  · 内核层：[KernelHideManager] 把名单解析成 uid，直写 KernelPatch 的
 *    KStorage 排除名单（group 1），写入后逐个回读校验。
 * 两者都不等于抹掉 syscall 45 / kpimg 内核特征 —— 那仍需隐藏 KPM，
 * UI 里会原样写出这个边界。
 *
 * 所有开关默认全开；配置只存本机 SharedPreferences，不上传、不写进 APK。
 */
object HideConfig {

    private const val PREFS = "huijui_hide_v1"
    private const val KEY_TARGETS = "targets"
    private const val PREFIX_OPT = "opt_"

    /** key → 用户可见标题；顺序即 UI 顺序。 */
    val OPTIONS: List<Pair<String, String>> = listOf(
        "su_links" to "su 路径收敛（可逆）",
        "manager_pkg" to "管理器包名与桌面图标",
        "kp_files" to "KernelPatch 残留（/data/adb/kp）",
        "kpm_traces" to "KPM 模块与临时 .kpm 残留",
        "patch_artifacts" to "修补产物（new-boot.img 等）",
        "other_root" to "Magisk / KSU / APatch 残留路径",
        "mount_hints" to "挂载点特征核查（/proc/mounts）",
        "prop_hints" to "系统属性特征核查（getprop）",
        "log_traces" to "日志与 ANR 痕迹",
        "target_cache" to "定向清理：隐藏名单内应用的检测缓存",
        "hide_icon" to "隐藏本应用桌面图标（pm hide，可恢复）"
    )

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun targets(c: Context): Set<String> =
        prefs(c).getStringSet(KEY_TARGETS, emptySet())?.toSet().orEmpty()

    fun setTargets(c: Context, pkgs: Set<String>) {
        prefs(c).edit().putStringSet(KEY_TARGETS, pkgs).apply()
    }

    /** 默认全开：首次进入就是最完整的清理覆盖面。 */
    fun isEnabled(c: Context, key: String): Boolean =
        prefs(c).getBoolean(PREFIX_OPT + key, true)

    fun setEnabled(c: Context, key: String, value: Boolean) {
        prefs(c).edit().putBoolean(PREFIX_OPT + key, value).apply()
    }

    fun enabledKeys(c: Context): Set<String> =
        OPTIONS.map { it.first }.filter { isEnabled(c, it) }.toSet()
}
