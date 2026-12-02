package com.huijui.sunext.edition.core.root

/** Fail-closed decisions shared by flash preflight and its unit tests. */
internal object FlashSafetyPolicy {
    const val MIN_BATTERY_PERCENT = 30

    fun batteryError(percent: Int): String? = when {
        percent !in 0..100 -> "无法确认电量，已停止刷写"
        percent < MIN_BATTERY_PERCENT -> "电量不足（$percent% < $MIN_BATTERY_PERCENT%），已停止刷写"
        else -> null
    }

    fun bootloaderError(flashLocked: String?, verifiedState: String?, vbmetaState: String?): String? {
        val locked = flashLocked == "1" || verifiedState == "green" || vbmetaState == "locked"
        val unlocked = flashLocked == "0" || verifiedState == "orange" || vbmetaState == "unlocked"
        return when {
            locked && unlocked -> "启动链属性互相矛盾，无法确认 AVB 状态，已停止刷写"
            locked -> "Bootloader/AVB 仍处于锁定状态，修改后的启动镜像可能无法启动，已停止刷写"
            !unlocked -> "无法确认 Bootloader/AVB 已解锁，已停止刷写"
            else -> null
        }
    }

    fun kernelError(canCheck: Boolean, matched: Boolean): String? = when {
        !canCheck -> "无法验证镜像内核版本，已停止刷写"
        !matched -> "镜像内核版本与当前系统不完全一致，已停止刷写"
        else -> null
    }

    fun requiresDeviceIdentity(partition: String): Boolean = partition == "vendor_boot" || partition == "dtbo"
}
