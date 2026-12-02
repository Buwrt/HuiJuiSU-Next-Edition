package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object PartitionBackupManager {
    data class BackupResult(
        val success: Boolean,
        val backupPath: String,
        val message: String,
        val device: String? = null,
        val slot: String? = null,
        val canonicalPath: String? = null
    )
    data class BackupInfo(val partition: String, val path: String, val fileName: String, val sizeBytes: Long,
        val timestamp: Long, val verified: Boolean = false)
    private const val BACKUP_DIR = PartitionBackupPolicy.DIRECTORY
    private fun q(value: String) = PartitionBackupPolicy.quote(value)
    val BACKUPABLE_PARTITIONS: List<Pair<String, String>> = listOf(
        "boot" to "boot（启动分区）", "init_boot" to "init_boot（A13+ 启动）", "vendor_boot" to "vendor_boot（厂商启动）",
        "dtbo" to "dtbo（设备树覆盖）", "persist" to "persist（设备身份）", "persistbak" to "persistbak（身份备份）",
        "modem" to "modem（基带）", "modem_1" to "modem_1（基带槽1）", "modem_2" to "modem_2（基带槽2）",
        "radio" to "radio（无线）", "fsg" to "fsg（文件系统）", "fsc" to "fsc（文件系统计数）",
        "nvram" to "nvram（NVRAM）", "nvdata" to "nvdata（网络数据）", "nvcfg" to "nvcfg（网络配置）",
        "protect1" to "protect1（保护分区）", "protect2" to "protect2（保护分区）"
    )
    fun canRestore(partition: String): Boolean = partition.trim().lowercase() in PartitionBackupPolicy.restorable
    fun canRestore(info: BackupInfo): Boolean = info.verified && canRestore(info.partition)
    suspend fun backupPartition(partition: String): BackupResult = withContext(Dispatchers.IO) {
        PartitionOperationCoordinator.mutex.withLock { backupLocked(partition) }
    }
    /** Call only while holding the shared partition-operation mutex. */
    internal suspend fun backupLocked(partition: String, fixedSlot: String? = null, fixedDevice: String? = null): BackupResult {
        val clean = partition.trim().lowercase()
        if (clean !in PartitionBackupPolicy.knownPartitions) return BackupResult(false, "", "分区名无效")
        var temporary: String? = null
        var metadataTemporary: String? = null
        try {
            val layout = PartitionDetector.detect()
            val slot = layout.slot ?: return BackupResult(false, "", layout.error ?: "无法确认当前槽位")
            if (layout.error != null) return BackupResult(false, "", layout.error)
            if (fixedSlot != null && fixedSlot != slot) return BackupResult(false, "", "当前槽位与指定备份槽位不一致")
            val resolution = layout.resolve(clean, slot)
            val entry = resolution.entry ?: return BackupResult(false, "", resolution.error ?: "找不到当前槽位的准确设备节点")
            val device = (if (fixedDevice == null) entry.path else fixedDevice.takeIf { path ->
                PartitionLayout.matchesDevice(clean, slot, path) && layout.entries.any {
                    it.path == path && it.canonicalPath == entry.canonicalPath && !it.logical
                }
            }) ?: return BackupResult(false, "", "指定备份设备与实时分区检测结果不一致")
            val size = InstallIo.partitionSize(device)
            if (size <= 0L || size != entry.sizeBytes) return BackupResult(false, "", "无法读取分区完整容量，或容量在检测后发生变化")
            check(InstallIo.run(PartitionBackupPolicy.directoryGuard()).ok) { "备份目录不可用或包含符号链接" }
            val token = UUID.randomUUID().toString().replace("-", "").take(12)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val path = "$BACKUP_DIR/${clean}_${stamp}_${token}.img"
            temporary = "$BACKUP_DIR/.pending-$token.img"
            metadataTemporary = "$BACKUP_DIR/.pending-$token.meta"
            val copied = InstallIo.run("umask 077; test \"${'$'}(readlink -f ${q(device)})\" = ${q(entry.canonicalPath)} && " +
                PartitionBackupPolicy.copyCommand(device, temporary, size), 120_000)
            check(copied.ok) { "分区未完整备份，未发布备份文件" }
            val hash = InstallIo.sha256File(temporary) ?: error("无法校验备份文件")
            val metadata = PartitionBackupPolicy.encode(PartitionBackupPolicy.Metadata(clean, slot, device, size, hash, entry.canonicalPath))
            val published = InstallIo.run("printf '%s' ${q(metadata)} > ${q(metadataTemporary)} && " +
                "chmod 0600 ${q(temporary)} ${q(metadataTemporary)} && sync && " +
                "mv ${q(temporary)} ${q(path)} && mv ${q(metadataTemporary)} ${q("$path.meta")} && sync")
            if (!published.ok) {
                InstallIo.run("rm -f ${q(path)} ${q("$path.meta")}")
                error("备份来源记录未完整保存，未报告成功")
            }
            pruneLocked(clean, slot)
            return BackupResult(true, path,
                "已完整备份 $clean${slot.ifEmpty { "（非 A/B）" }} (${size / 1024 / 1024}MB)，SHA-256 已记录",
                device = device, slot = slot, canonicalPath = entry.canonicalPath)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { return BackupResult(false, "", failure.message ?: "备份失败")
        } finally {
            withContext(NonCancellable) {
                val pending = listOfNotNull(temporary, metadataTemporary)
                if (pending.isNotEmpty()) InstallIo.run("rm -f " + pending.joinToString(" ", transform = ::q), 5_000)
            }
        }
    }
    suspend fun restorePartition(partition: String, backupPath: String): Boolean = withContext(Dispatchers.IO) {
        PartitionOperationCoordinator.mutex.withLock { restoreLocked(partition, backupPath) }
    }
    internal suspend fun restoreLocked(partition: String, backupPath: String): Boolean {
        val clean = partition.trim().lowercase()
        if (!canRestore(clean) || !PartitionBackupPolicy.managedPath(backupPath) ||
            PartitionBackupPolicy.partitionOf(backupPath.substringAfterLast('/')) != clean) return false
        val metadata = readMetadata(backupPath) ?: return false
        val layout = PartitionDetector.detect()
        val slot = layout.slot ?: return false
        if (layout.error != null || metadata.partition != clean || metadata.slot != slot ||
            !PartitionLayout.matchesDevice(clean, slot, metadata.device)) return false
        val target = layout.resolve(clean, slot).entry ?: return false
        if (metadata.canonicalPath != null && metadata.canonicalPath != target.canonicalPath) return false
        if (layout.entries.none { it.path == metadata.device && it.canonicalPath == target.canonicalPath && !it.logical }) return false
        if (!InstallIo.run(PartitionBackupPolicy.fileGuard(backupPath)).ok ||
            InstallIo.size(backupPath) != metadata.bytes || InstallIo.partitionSize(metadata.device) != metadata.bytes ||
            InstallIo.sha256File(backupPath) != metadata.sha256) return false
        return InstallIo.writeImageLocked(backupPath, metadata.device, metadata.canonicalPath).ok
    }
    suspend fun listAllBackups(): Map<String, List<BackupInfo>> = withContext(Dispatchers.IO) { inventory() }
    private suspend fun inventory(): Map<String, List<BackupInfo>> {
        val listed = InstallIo.run("test -d $BACKUP_DIR && test ! -L /data/adb/huijuisu && test ! -L $BACKUP_DIR && " +
            "test \"${'$'}(readlink -f $BACKUP_DIR)\" = $BACKUP_DIR && ls -1 $BACKUP_DIR")
        if (!listed.ok) return emptyMap()
        val result = mutableListOf<BackupInfo>()
        for (name in listed.output.lineSequence().take(1024)) {
            val partition = PartitionBackupPolicy.partitionOf(name) ?: continue
            val path = "$BACKUP_DIR/$name"
            val stat = InstallIo.run(PartitionBackupPolicy.fileGuard(path) + " && stat -c '%s %Y' ${q(path)}")
            if (!stat.ok) continue
            val fields = stat.output.trim().split(Regex("\\s+"))
            val bytes = fields.getOrNull(0)?.toLongOrNull()?.takeIf { it > 0 } ?: continue
            val seconds = fields.getOrNull(1)?.toLongOrNull()?.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1000 } ?: continue
            val metadata = readMetadata(path)
            result += BackupInfo(partition, path, name, bytes, seconds * 1000,
                metadata?.partition == partition && metadata.bytes == bytes)
        }
        return result.groupBy { it.partition }.mapValues { (_, files) -> files.sortedByDescending { it.timestamp } }
    }
    suspend fun deleteBackup(backupPath: String): Boolean = withContext(Dispatchers.IO) {
        PartitionOperationCoordinator.mutex.withLock { deleteLocked(backupPath) }
    }
    private suspend fun deleteLocked(path: String): Boolean {
        if (!PartitionBackupPolicy.managedPath(path)) return false
        return InstallIo.run("test ! -L /data/adb/huijuisu && test ! -L $BACKUP_DIR && " +
            "test \"${'$'}(readlink -f $BACKUP_DIR)\" = $BACKUP_DIR && test ! -L ${q(path)} && " +
            "test ! -L ${q("$path.meta")} && rm -f ${q(path)} ${q("$path.meta")} && test ! -e ${q(path)}").ok
    }
    suspend fun pruneOldBackups(partition: String) = withContext(Dispatchers.IO) {
        PartitionOperationCoordinator.mutex.withLock { readSlot()?.let { pruneLocked(partition, it) } }
    }
    private suspend fun pruneLocked(partition: String, slot: String) {
        if (partition !in PartitionBackupPolicy.knownPartitions) return
        val matching = inventory()[partition].orEmpty().filter { readMetadata(it.path)?.slot == slot }
        for (old in matching.drop(FlashGuard.MAX_BACKUP_VERSIONS)) deleteLocked(old.path)
    }
    private suspend fun readMetadata(path: String): PartitionBackupPolicy.Metadata? {
        if (!PartitionBackupPolicy.managedPath(path)) return null
        val result = InstallIo.run(PartitionBackupPolicy.fileGuard("$path.meta") +
            " && test \"${'$'}(stat -c %s ${q("$path.meta")})\" -le 1024 && cat ${q("$path.meta")}")
        return if (result.ok) PartitionBackupPolicy.parse(result.output) else null
    }
    internal suspend fun readSlot(): String? = PartitionDetector.detect().let { layout ->
        layout.slot.takeIf { layout.error == null }
    }
}
