package com.huijui.sunext.edition.core.root

/** A read-only inventory. A discovered node never grants permission to flash it. */
object PartitionLayout {
    private val bootNames = setOf("boot", "init_boot", "vendor_boot", "dtbo")
    private val logicalNames = setOf("system", "system_ext", "vendor", "product", "odm",
        "system_dlkm", "vendor_dlkm", "odm_dlkm")
    private val knownNames = bootNames + setOf("persist", "persistbak", "modem", "modem_1",
        "modem_2", "radio", "fsg", "fsc", "nvram", "nvdata", "nvcfg", "protect1", "protect2")
    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")
    private val aliasPattern = Regex("/dev/block/(?:by-name|bootdevice/by-name|platform/(?:[A-Za-z0-9_.:@+-]+/){1,4}by-name)/[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")
    private val blockPattern = Regex("/dev/block/(?:[A-Za-z0-9_.:@+-]+/)*[A-Za-z0-9_.:@+-]+")
    private val properties = setOf("ro.boot.slot_suffix", "ro.boot.slot", "ro.build.ab_update",
        "ro.boot.dynamic_partitions", "ro.boot.dynamic_partitions_retrofit", "ro.virtual_ab.enabled")

    data class Entry(
        val name: String,
        val path: String,
        val canonicalPath: String,
        val sizeBytes: Long,
        val readOnly: Boolean?,
        val logical: Boolean
    )

    data class Resolution(val entry: Entry?, val error: String?)

    data class Snapshot(
        val slot: String?,
        val entries: List<Entry>,
        val dynamicPartitions: Boolean?,
        val virtualAb: Boolean?,
        val error: String?,
        val scannedAtMs: Long
    ) {
        /** Conflicting aliases, unknown capacity and mapper devices cannot be boot targets. */
        fun resolve(partition: String, requestedSlot: String? = slot): Resolution {
            if (error != null) return Resolution(null, error)
            if (slot == null || requestedSlot == null || requestedSlot != slot || !validSlot(requestedSlot))
                return Resolution(null, "无法确认当前活动槽位")
            if (partition !in knownNames) return Resolution(null, "此分区仅供查看，不能作为启动刷写或备份目标")
            val names = if (requestedSlot.isEmpty()) listOf(partition)
                else if (partition in bootNames) listOf("$partition$requestedSlot")
                else listOf("$partition$requestedSlot", partition)
            for (name in names) {
                val found = entries.filter { it.name == name && approvedAlias(it.path) }
                if (found.isEmpty()) continue
                if (found.map { it.canonicalPath }.distinct().size != 1)
                    return Resolution(null, "$name 的多个别名指向不同设备，已停止操作")
                val canonical = found.first().canonicalPath
                val overlappingBootTarget = entries.any { other ->
                    approvedAlias(other.path) && other.canonicalPath == canonical && other.name != name &&
                        baseName(other.name) in bootNames &&
                        (baseName(other.name) != baseName(name) ||
                            (other.name != baseName(other.name) && name != baseName(name)))
                }
                if (overlappingBootTarget)
                    return Resolution(null, "$name 与其他启动分区或槽位指向同一设备，已停止操作")
                if (found.any { it.logical }) return Resolution(null, "$name 指向逻辑映射设备，不能直接操作")
                if (found.any { it.sizeBytes <= 0 } || found.map { it.sizeBytes }.distinct().size != 1)
                    return Resolution(null, "无法确认 $name 的完整容量")
                if (found.mapNotNull { it.readOnly }.distinct().size > 1)
                    return Resolution(null, "$name 的只读状态互相矛盾")
                val readOnly = found.mapNotNull { it.readOnly }.firstOrNull()
                return Resolution(found.first().copy(readOnly = readOnly), null)
            }
            return Resolution(null, "未发现当前槽位的 ${names.first()} 块设备")
        }

        fun findExact(name: String): Entry? {
            val found = entries.filter { it.name == name }
            return found.firstOrNull()?.takeIf { found.map { item -> item.canonicalPath }.distinct().size == 1 }
        }
    }

    fun baseName(name: String): String = name.removeSuffix("_a").removeSuffix("_b")
    private fun validSlot(slot: String?) = slot in setOf("", "_a", "_b")
    private fun cleanSegments(path: String) = path.split('/').none { it == "." || it == ".." }
    fun approvedAlias(path: String) = aliasPattern.matches(path) && cleanSegments(path)
    fun approvedBlockPath(path: String) = blockPattern.matches(path) && cleanSegments(path)

    fun matchesDevice(partition: String, slot: String, path: String): Boolean {
        if (partition !in knownNames || !validSlot(slot) || !approvedAlias(path)) return false
        val name = path.substringAfterLast('/')
        return name == "$partition$slot" || (partition !in bootNames && name == partition)
    }

    /** Parse only complete scans; errors and truncated output must never look like non-A/B. */
    internal fun parse(output: String, commandOk: Boolean, now: Long = System.currentTimeMillis()): Snapshot {
        fun failed(reason: String) = Snapshot(null, emptyList(), null, null, reason, now)
        if (!commandOk) return failed("分区扫描失败，请确认 Root 授权后重新检测")
        val lines = output.trim().lineSequence().toList()
        if (lines.firstOrNull() != "HUI_PARTITIONS_V1" || lines.lastOrNull() != "HUI_PARTITIONS_END" || lines.size > 1036)
            return failed("分区扫描不完整，请重新检测")
        val props = mutableMapOf<String, String>()
        val finalSlot = mutableMapOf<String, String>()
        val entries = mutableListOf<Entry>()
        for (line in lines.drop(1).dropLast(1)) {
            val fields = line.split('\t')
            when (fields.firstOrNull()) {
                "P", "Q" -> {
                    if (fields.size != 3 || fields[1] !in properties) return failed("分区属性响应无效")
                    val target = if (fields[0] == "P") props else finalSlot
                    if (target.put(fields[1], fields[2]) != null) return failed("分区属性响应重复")
                }
                "B" -> {
                    if (fields.size != 6) return failed("分区节点响应无效")
                    val name = fields[1]
                    val path = fields[2]
                    val canonical = fields[3]
                    val size = fields[4]
                    val ro = fields[5]
                    val mapper = path == "/dev/block/mapper/$name" || path.matches(Regex("/dev/block/dm-[0-9]+"))
                    if (!namePattern.matches(name) || (!approvedAlias(path) && !mapper) ||
                        !approvedBlockPath(canonical) || (approvedAlias(path) && path.substringAfterLast('/') != name) ||
                        size.toLongOrNull() == null || size.toLong() < 0 || ro !in setOf("0", "1", "?"))
                        return failed("分区节点或容量响应无效")
                    val logical = mapper || canonical.substringAfterLast('/').matches(Regex("dm-[0-9]+")) ||
                        canonical.startsWith("/dev/block/mapper/")
                    entries += Entry(name, path, canonical, size.toLong(), when (ro) { "0" -> false; "1" -> true; else -> null }, logical)
                }
                else -> return failed("分区扫描包含无法识别的响应")
            }
        }
        if (props.keys != properties || finalSlot.keys != setOf("ro.boot.slot_suffix", "ro.boot.slot") ||
            finalSlot.any { (key, value) -> props[key] != value }) return failed("扫描期间槽位发生变化或属性缺失")
        if (entries.groupBy { it.name to it.path }.any { (_, values) -> values.distinct().size > 1 })
            return failed("扫描期间分区节点发生变化，请重新检测")
        val unique = entries.distinct()
        val physicalBoot = unique.filter { baseName(it.name) in bootNames && !it.logical && approvedAlias(it.path) }
        val suffix = props.getValue("ro.boot.slot_suffix")
        val shortSlot = props.getValue("ro.boot.slot")
        val ab = booleanProperty(props["ro.build.ab_update"])
        val reported = listOfNotNull(suffix.takeIf { it.isNotEmpty() }, shortSlot.takeIf { it.isNotEmpty() }?.let { "_$it" })
        val slotted = physicalBoot.any { it.name.endsWith("_a") || it.name.endsWith("_b") }
        val slot = when {
            suffix !in setOf("", "_a", "_b") || shortSlot !in setOf("", "a", "b") -> null
            reported.distinct().size > 1 -> null
            reported.isNotEmpty() && ab != false -> reported.first()
            reported.isNotEmpty() -> null
            ab == true || slotted -> null
            physicalBoot.any { it.name == "boot" && it.sizeBytes > 0 } -> ""
            else -> null
        }
        val dynamicFlag = booleanProperty(props["ro.boot.dynamic_partitions"])
        val retrofit = booleanProperty(props["ro.boot.dynamic_partitions_retrofit"])
        val logicalEvidence = unique.any { it.logical && baseName(it.name) in logicalNames }
        val dynamic = when {
            dynamicFlag == true || retrofit == true || logicalEvidence -> true
            dynamicFlag == false -> false
            else -> null
        }
        return Snapshot(slot, unique, dynamic, booleanProperty(props["ro.virtual_ab.enabled"]),
            if (slot == null) "无法确认活动槽位：启动属性缺失、互相矛盾或未发现可核实的启动分区" else null, now)
    }

    private fun booleanProperty(value: String?): Boolean? = when (value) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}
