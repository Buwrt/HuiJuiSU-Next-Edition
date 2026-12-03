package com.huijui.sunext.edition

/** Single navigation contract for tabs, tools and restored WebUI arguments. */
object AppRoutes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val TOOLS = "tool"
    const val SUPERUSER = "superuser"
    const val MODULES = "module"
    const val SETTINGS = "settings"
    const val HUI_MODE = "hui_mode"
    const val HUI_CORE = "hui_core"
    const val CORE_OVERRIDE = "core_override"
    const val KERNEL_MODULES = "kernel_modules"
    const val EFFECTS = "effects_gallery"
    const val FLASH = "toolbox_flash"
    /** 首页 Root 状态卡点击进入：KernelPatch 修补 / 安装模式选择。 */
    const val KP_INSTALL = "kp_install"
    /** KPM（内核补丁模块）加载 / 卸载 / 控制。 */
    const val KPM = "kpm"
    const val CONSOLE = "toolbox_console"
    const val BACKUP = "toolbox_backup"
    const val CPU = "toolbox_cpu"
    const val TWEAKS = "toolbox_tweaks"
    const val AUDIT = "toolbox_audit"
    const val APPS = "toolbox_apps"
    const val HARDWARE = "toolbox_hardware"
    const val SENSORS = "toolbox_sensors"
    const val SCREEN_TEST = "toolbox_screentest"
    const val QUICK_ACTION = "toolbox_quickaction"
    const val PERMISSIONS = "toolbox_permissions"
    const val ARK = "toolbox_ark"
    const val HIDING = "toolbox_hiding"
    const val THEME = "themesettings"
    const val LANGUAGE = "language_settings"
    const val ABOUT = "about"
    const val DIAGNOSTICS = "diagnostics"
    const val CRASH_LOG = "crash_log"
    const val APPEARANCE_BACKUP = "appearance_backup"
    const val MIGRATION_CHECK = "migration_check"
    const val MODULE_WEBUI = "module_webui?name={name}&path={path}"

    val topLevel = setOf(HOME, TOOLS, SUPERUSER, MODULES, SETTINGS)
}
