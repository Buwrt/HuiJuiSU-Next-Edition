package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.sync.Mutex

internal object PartitionOperationCoordinator { val mutex = Mutex() }

/** Names and provenance for root-owned partition snapshots. Legacy files are inventory only. */
internal object PartitionBackupPolicy {
    const val DIRECTORY = "/data/adb/huijuisu/backup"
    val restorable = setOf("boot", "init_boot", "vendor_boot", "dtbo")
    val knownPartitions = restorable + setOf("persist", "persistbak", "modem", "modem_1", "modem_2",
        "radio", "fsg", "fsc", "nvram", "nvdata", "nvcfg", "protect1", "protect2")
    private val namePattern = Regex("([a-z][a-z0-9_]*)_[0-9]{8}_[0-9]{6}(?:_[a-f0-9]{12})?\\.img")
    data class Metadata(val partition: String, val slot: String, val device: String, val bytes: Long,
        val sha256: String, val canonicalPath: String? = null)

    fun partitionOf(name: String): String? = namePattern.matchEntire(name)?.groupValues?.get(1)
        ?.takeIf { it in knownPartitions }
    fun managedPath(path: String): Boolean = path == "$DIRECTORY/${path.substringAfterLast('/')}" &&
        partitionOf(path.substringAfterLast('/')) != null
    fun validSlot(slot: String) = slot in setOf("", "_a", "_b")
    fun deviceCandidates(partition: String, slot: String): List<String> {
        if (partition !in knownPartitions || !validSlot(slot)) return emptyList()
        val names = if (slot.isEmpty()) listOf(partition) else if (partition in restorable)
            listOf("$partition$slot") else listOf("$partition$slot", partition)
        return names.map { "/dev/block/by-name/$it" }
    }
    fun flashDevice(device: String) = restorable.any { base ->
        listOf("", "_a", "_b").any { PartitionLayout.matchesDevice(base, it, device) }
    }
    fun flashDeviceForSlot(device: String, slot: String): Boolean = validSlot(slot) &&
        restorable.any { base -> PartitionLayout.matchesDevice(base, slot, device) }
    fun quote(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"
    fun directoryGuard() = "test ! -L /data/adb/huijuisu && test ! -L $DIRECTORY && " +
        "mkdir -p $DIRECTORY && chmod 0700 $DIRECTORY && test \"${'$'}(readlink -f $DIRECTORY)\" = $DIRECTORY"
    fun fileGuard(path: String) = "test -f ${quote(path)} && test ! -L ${quote(path)}"
    fun copyCommand(device: String, temporary: String, bytes: Long): String {
        require(bytes > 0)
        return "test -b ${quote(device)} && dd if=${quote(device)} of=${quote(temporary)} bs=1M conv=fsync && " +
            "sync && test \"${'$'}(stat -c %s ${quote(temporary)})\" = ${quote(bytes.toString())}"
    }
    fun encode(meta: Metadata): String {
        require(meta.partition in knownPartitions && validSlot(meta.slot) &&
            PartitionLayout.matchesDevice(meta.partition, meta.slot, meta.device) && meta.bytes > 0 &&
            Regex("[a-f0-9]{64}").matches(meta.sha256))
        require(meta.canonicalPath == null || PartitionLayout.approvedBlockPath(meta.canonicalPath))
        val version = if (meta.canonicalPath == null) "HUI_BACKUP_V1" else "HUI_BACKUP_V2"
        return "$version\npartition=${meta.partition}\nslot=${meta.slot}\ndevice=${meta.device}\nbytes=${meta.bytes}\nsha256=${meta.sha256}\n" +
            (meta.canonicalPath?.let { "canonical=$it\n" } ?: "")
    }
    fun parse(text: String): Metadata? = runCatching {
        val lines = text.trimEnd('\n').split('\n')
        val version = lines.firstOrNull()
        val version2 = version == "HUI_BACKUP_V2"
        require((version == "HUI_BACKUP_V1" && lines.size == 6) || (version2 && lines.size == 7))
        val pairs = lines.drop(1).map { line ->
            require('=' in line)
            line.substringBefore('=') to line.substringAfter('=')
        }
        val keys = setOf("partition", "slot", "device", "bytes", "sha256") + if (version2) setOf("canonical") else emptySet()
        require(pairs.size == keys.size && pairs.map { it.first }.toSet() == keys)
        val values = pairs.toMap()
        Metadata(values.getValue("partition"), values.getValue("slot"), values.getValue("device"),
            values.getValue("bytes").toLong(), values.getValue("sha256"),
            if (version2) values.getValue("canonical") else null).also { encode(it) }
    }.getOrNull()
}
