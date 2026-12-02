package com.huijui.sunext.edition.core.root

import android.content.Context
import android.os.BatteryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 🛡️ HUI 防格机 / 防格基带硬性保护层
 *
 * 设计目标：任何"刷入"操作之前，物理拦截一切可能变砖或丢数据的路径。
 *
 * 三层防护：
 *   1. 白名单：仅 boot / init_boot / vendor_boot / dtbo 允许刷入
 *   2. 黑名单：基带 / 校准 / 系统数据 / Bootloader / TEE 全部物理拦截
 *   3. 大小上限：每个分区有明确上限，防误把大文件刷进小分区
 *
 * 环境预检：
 *   - 电量 ≥ 30%
 *   - 备份目录可写
 *   - A/B slot 提示
 *   - 高级模式开关
 *
 * 使用约定：
 *   - preflightEnvironment(context) 每次刷入前调一次
 *   - validatePartition(targetPartition) 每个任务 detect 后调
 *   - validateFileSize(filePath, partition) 刷入前调
 */
object FlashGuard {

    /** 白名单：仅这些分区允许刷入 */
    private val ALLOWED_PARTITIONS = setOf(
        "boot",
        "init_boot",
        "vendor_boot",
        "dtbo"
    )

    /**
     * 黑名单：物理拦截，永远不允许刷入
     *
     * 分类整理，方便未来扩展：
     * - 基带 / 无线：刷错直接丢信号、无 IMEI
     * - 设备身份 / 校准：刷错指纹失效、保修信息丢失
     * - 系统数据：刷错丢用户数据、系统无法启动
     * - Bootloader / TEE：刷错直接变砖
     */
    private val FORBIDDEN_PARTITIONS = setOf(
        // ===== 基带 / 无线 =====
        "modem", "modem_1", "modem_2",
        "radio", "fsg", "fsc",
        "nvram", "nvdata", "nvcfg", "nvdata_backup", "nvdata_bak",
        // ===== 设备身份 / 校准 =====
        "persist", "persistbak", "persist_bak",
        "protect1", "protect2",
        "frp", "efs", "sec_efs", "modemst1", "modemst2",
        // ===== 系统数据 =====
        "userdata", "metadata", "cache", "misc",
        "super", "system", "system_ext", "vendor", "product", "odm",
        "my_product", "my_stock", "my_heytap", "my_carrier", "my_region",
        "oem", "preload", "cust",
        // ===== Bootloader / TEE =====
        "abl", "xbl", "xbl_config", "tz", "hyp", "keymaster", "devcfg",
        "cmnlib", "cmnlib64", "mdtp", "mdtpsecapp", "sbl1",
        "devinfo", "apdp", "msadp", "dip"
    )

    /** 大小上限（字节） */
    private val SIZE_LIMITS = mapOf(
        "boot" to 128L * 1024 * 1024,
        "init_boot" to 128L * 1024 * 1024,
        "vendor_boot" to 128L * 1024 * 1024,
        "dtbo" to 32L * 1024 * 1024
    )

    /** 最小电量 */
    private const val MIN_BATTERY_PERCENT = FlashSafetyPolicy.MIN_BATTERY_PERCENT

    /** 备份目录 */
    const val BACKUP_DIR = "/data/adb/huijuisu/backup"

    /** 备份保留份数（段 B 用） */
    const val MAX_BACKUP_VERSIONS = 3

    data class PreflightResult(
        val passed: Boolean,
        val errors: List<String>,
        val warnings: List<String>
    )

    data class PartitionValidation(
        val allowed: Boolean,
        val reason: String
    )

    /**
     * 🚨 环境预检（每次刷入前调一次）
     */
    suspend fun preflightEnvironment(
        context: Context,
        advancedMode: Boolean,
        layout: PartitionLayout.Snapshot? = null
    ): PreflightResult = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        // 1. 电量检查
        val battery = readBatteryPercent(context)
        FlashSafetyPolicy.batteryError(battery)?.let(errors::add)
        if (battery in MIN_BATTERY_PERCENT..39) {
            warnings.add("电量较低（$battery%），建议充到 50% 以上再刷")
        }

        val flashLocked = InstallIo.run("getprop ro.boot.flash.locked", 5_000)
        val verifiedState = InstallIo.run("getprop ro.boot.verifiedbootstate", 5_000)
        val vbmetaState = InstallIo.run("getprop ro.boot.vbmeta.device_state", 5_000)
        FlashSafetyPolicy.bootloaderError(
            flashLocked.output.takeIf { flashLocked.ok }?.trim(),
            verifiedState.output.takeIf { verifiedState.ok }?.trim(),
            vbmetaState.output.takeIf { vbmetaState.ok }?.trim()
        )?.let(errors::add)

        // Slot lookup failure is different from an explicitly reported non-A/B device.
        val detected = layout ?: PartitionDetector.detect()
        val slotSuffix = detected.slot
        detected.error?.let(errors::add)
        if (slotSuffix == null) {
            if (detected.error == null) errors.add("无法确认当前启动槽位，已停止刷写")
        } else if (slotSuffix.isNotEmpty()) {
            warnings.add("A/B 设备，当前活动 slot：$slotSuffix")
        }
        if (detected.error == null && listOf("boot", "init_boot").none {
                detected.resolve(it).entry?.readOnly == false
            }) {
            errors.add("没有检测到可确认容量和可写状态的 boot / init_boot 分区")
        }
        if (detected.dynamicPartitions == true) warnings.add("已检测到动态逻辑分区；super 和系统逻辑分区仅供查看")

        val backupProbe = HuijuiShell.exec(
            "mkdir -p $BACKUP_DIR && test -w $BACKUP_DIR && echo ok || echo fail"
        )
        if (!backupProbe.isSuccess || !backupProbe.out.joinToString("").contains("ok")) {
            errors.add("备份目录 $BACKUP_DIR 不可写，已停止刷写")
        }

        // Advanced mode changes messaging only; it cannot bypass safety checks.
        if (advancedMode) {
            warnings.add("⚠️ 高级模式已开启；安全拦截仍然生效")
        }

        PreflightResult(errors.isEmpty(), errors, warnings)
    }

    /**
     * 🚨 分区白名单 / 黑名单校验（每个任务 detect 后调）
     */
    fun validatePartition(partition: String): PartitionValidation {
        val p = partition.lowercase().trim()
        if (p.isBlank() || p == "unknown" || p == "error") {
            return PartitionValidation(false, "分区名无效：$partition")
        }
        if (p in FORBIDDEN_PARTITIONS) {
            return PartitionValidation(
                false,
                "分区 $p 在禁刷黑名单（基带/校准/系统数据/Bootloader）"
            )
        }
        if (p !in ALLOWED_PARTITIONS) {
            return PartitionValidation(
                false,
                "分区 $p 不在白名单（仅允许 ${ALLOWED_PARTITIONS.joinToString()}）"
            )
        }
        return PartitionValidation(true, "允许刷入 $p")
    }

    /**
     * 🚨 文件大小校验（刷入前调）
     */
    suspend fun validateFileSize(filePath: String, partition: String): Boolean {
        val limit = SIZE_LIMITS[partition.lowercase().trim()] ?: return false
        // 走常驻 shell 统计，不再每个文件 ProcessBuilder 起一个 su（那会在批量刷入时
        // 每个文件都卡一次授权/进程创建，而且 waitFor 没有超时）
        val size = InstallIo.size(filePath)
        return size in 1..limit
    }

    /** 允许备份但禁止刷入的分区（段 B 备份 / 段 C 恢复时用） */
    fun isBackupOnly(partition: String): Boolean {
        val p = partition.lowercase().trim()
        return p == "persist" || p == "persistbak" || p == "persist_bak"
    }

    private fun readBatteryPercent(context: Context): Int {
        return try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Exception) {
            -1
        }
    }

    /**
     * 给 UI 用的实时快照 —— 让用户在**选镜像之前**就看到能不能刷，
     * 而不是点了确认、对话框关掉之后才发现预检没过。
     */
    data class GuardSnapshot(
        val batteryPercent: Int,
        val slotSuffix: String,
        val backupWritable: Boolean,
        val canFlash: Boolean,
        val blockReason: String?
    )

    suspend fun snapshot(context: Context, layout: PartitionLayout.Snapshot? = null): GuardSnapshot = withContext(Dispatchers.IO) {
        val battery = readBatteryPercent(context)
        val detected = layout ?: PartitionDetector.detect()
        val slot = detected.slot.orEmpty()
        val backupOk = HuijuiShell.exec(
            "mkdir -p $BACKUP_DIR && test -w $BACKUP_DIR && echo ok || echo fail"
        ).out.joinToString("").contains("ok")

        val preflight = preflightEnvironment(context, advancedMode = false, layout = detected)
        val reason = preflight.errors.firstOrNull()

        GuardSnapshot(
            batteryPercent = battery,
            slotSuffix = slot,
            backupWritable = backupOk,
            canFlash = preflight.passed,
            blockReason = reason
        )
    }
}
