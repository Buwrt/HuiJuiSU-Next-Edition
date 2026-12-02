package com.huijui.sunext.edition.core.root

/** Only the fixed legacy history location is allowed; no archive content is trusted. */
internal object ArkSnapshotPolicy {
    const val DIRECTORY = "/sdcard/HuiJuiSU/Ark"
    const val BLOCKED_REASON = "旧方舟格式无法验证设备、Root 后端及模块兼容性，已停用创建与恢复。" +
        "请通过外观备份迁移界面设置；Root 授权与模块须在目标后端重新确认。"
    private val fileName = Regex("ark_[0-9]{8}_[0-9]{6}\\.huiark")

    data class InventoryEntry(val fileName: String, val sizeBytes: Long)

    fun isManagedPath(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return fileName.matches(name) && path == "$DIRECTORY/$name"
    }

    fun parseInventory(lines: List<String>): List<InventoryEntry> = lines.mapNotNull { line ->
        val fields = line.split('\t')
        if (fields.size != 2 || !isManagedPath("$DIRECTORY/${fields[0]}")) return@mapNotNull null
        val bytes = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
        InventoryEntry(fields[0], bytes)
    }.distinctBy { it.fileName }
}
