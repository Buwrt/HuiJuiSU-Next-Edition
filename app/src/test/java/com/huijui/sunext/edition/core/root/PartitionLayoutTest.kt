package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class PartitionLayoutTest {
    private val bootBytes = 64L * 1024 * 1024

    private fun node(
        name: String,
        device: String = "/dev/block/sda1",
        directory: String = "/dev/block/by-name",
        bytes: Long = bootBytes,
        readOnly: String = "0"
    ) = "B\t$name\t$directory/$name\t$device\t$bytes\t$readOnly"

    private fun scan(
        vararg nodes: String,
        suffix: String = "",
        shortSlot: String = "",
        ab: String = "",
        dynamic: String = "",
        retrofit: String = "",
        virtualAb: String = "",
        endSuffix: String = suffix,
        endShortSlot: String = shortSlot
    ) = buildString {
        appendLine("HUI_PARTITIONS_V1")
        appendLine("P\tro.boot.slot_suffix\t$suffix")
        appendLine("P\tro.boot.slot\t$shortSlot")
        appendLine("P\tro.build.ab_update\t$ab")
        appendLine("P\tro.boot.dynamic_partitions\t$dynamic")
        appendLine("P\tro.boot.dynamic_partitions_retrofit\t$retrofit")
        appendLine("P\tro.virtual_ab.enabled\t$virtualAb")
        nodes.forEach(::appendLine)
        appendLine("Q\tro.boot.slot_suffix\t$endSuffix")
        appendLine("Q\tro.boot.slot\t$endShortSlot")
        appendLine("HUI_PARTITIONS_END")
    }

    private fun parse(text: String) = PartitionLayout.parse(text, commandOk = true, now = 1234L)

    @Test fun actualUnsuffixedBootConfirmsSingleSlotDeviceWithoutGuessingAndroidVersion() {
        val snapshot = parse(scan(node("boot"), node("vendor_boot", device = "/dev/block/sda2")))
        assertNull(snapshot.error)
        assertEquals("", snapshot.slot)
        assertEquals(1234L, snapshot.scannedAtMs)
        val boot = snapshot.resolve("boot")
        assertNull(boot.error)
        assertEquals("/dev/block/by-name/boot", boot.entry?.path)
        assertEquals(bootBytes, boot.entry?.sizeBytes)
        assertEquals(false, boot.entry?.readOnly)
        assertNull(snapshot.resolve("init_boot").entry)
    }

    @Test fun bothAbSlotsResolveOnlyTheReportedActiveBSlot() {
        val snapshot = parse(scan(node("boot_a"), node("boot_b", device = "/dev/block/sda2"),
            node("init_boot_a", device = "/dev/block/sda3"), node("init_boot_b", device = "/dev/block/sda4"),
            suffix = "_b", shortSlot = "b", ab = "true"))
        assertNull(snapshot.error)
        assertEquals("_b", snapshot.slot)
        assertEquals("/dev/block/by-name/boot_b", snapshot.resolve("boot").entry?.path)
        assertEquals("/dev/block/sda4", snapshot.resolve("init_boot").entry?.canonicalPath)
        assertNull(snapshot.resolve("boot", "_a").entry)
        assertNull(snapshot.resolve("boot", "").entry)
    }

    @Test fun shortBootSlotPropertyIsAnIndependentSourceWhenSuffixIsMissing() {
        val snapshot = parse(scan(node("boot_a"), shortSlot = "a", ab = "true"))
        assertNull(snapshot.error)
        assertEquals("_a", snapshot.slot)
        assertNotNull(snapshot.resolve("boot").entry)
    }

    @Test fun conflictingBootSlotPropertiesBlockEvenWhenBothSlotsExist() {
        val snapshot = parse(scan(node("boot_a"), node("boot_b", device = "/dev/block/sda2"),
            suffix = "_a", shortSlot = "b", ab = "true"))
        assertNull(snapshot.slot)
        assertNotNull(snapshot.error)
        assertNull(snapshot.resolve("boot").entry)
        assertEquals(2, snapshot.entries.size)
    }

    @Test fun suffixedBootNodesWithoutSlotPropertiesCannotBeMistakenForNonAb() {
        val snapshot = parse(scan(node("boot"), node("boot_a", device = "/dev/block/sda2")))
        assertNull(snapshot.slot)
        assertNotNull(snapshot.error)
        assertNull(snapshot.resolve("boot").entry)
    }

    @Test fun abPropertyWithoutCurrentSlotCannotFallBackToBareBoot() {
        val snapshot = parse(scan(node("boot"), ab = "1"))
        assertNull(snapshot.slot)
        assertNull(snapshot.resolve("boot").entry)
    }

    @Test fun invalidSlotPropertyCannotFallBackToBareBoot() {
        for ((suffix, shortSlot) in listOf("_c" to "", "a" to "", "" to "_a", "" to "c")) {
            val snapshot = parse(scan(node("boot"), suffix = suffix, shortSlot = shortSlot))
            assertNull("$suffix/$shortSlot", snapshot.slot)
            assertNull(snapshot.resolve("boot").entry)
        }
    }

    @Test fun explicitNonAbPropertyContradictingAReportedSlotBlocksResolution() {
        val snapshot = parse(scan(node("boot_a"), suffix = "_a", ab = "false"))
        assertNull(snapshot.slot)
        assertNotNull(snapshot.error)
    }

    @Test fun slotChangeDuringScanDiscardsInventory() {
        val snapshot = parse(scan(node("boot_a"), suffix = "_a", endSuffix = "_b"))
        assertNull(snapshot.slot)
        assertNotNull(snapshot.error)
        assertTrue(snapshot.entries.isEmpty())
    }

    @Test fun absentInitBootStaysAbsentAndBootRemainsAvailable() {
        val snapshot = parse(scan(node("boot_a"), suffix = "_a"))
        val initBoot = snapshot.resolve("init_boot")
        assertNull(initBoot.entry)
        assertNotNull(initBoot.error)
        assertEquals("boot_a", snapshot.resolve("boot").entry?.name)
    }

    @Test fun bareBootAliasCannotSubstituteForMissingActiveSlot() {
        val snapshot = parse(scan(node("boot"), node("boot_b", device = "/dev/block/sda2"), suffix = "_a"))
        assertNull(snapshot.error)
        assertNull(snapshot.resolve("boot").entry)
    }

    @Test fun alternateAliasDirectoriesResolveOnePhysicalBlockDevice() {
        val directories = listOf("/dev/block/bootdevice/by-name", "/dev/block/platform/soc/1d84000.ufshc/by-name")
        val snapshot = parse(scan(*directories.map { node("boot_a", directory = it) }.toTypedArray(), suffix = "_a"))
        assertNull(snapshot.error)
        assertEquals("/dev/block/sda1", snapshot.resolve("boot").entry?.canonicalPath)
        assertEquals("${directories.first()}/boot_a", snapshot.resolve("boot").entry?.path)
        assertNotNull(snapshot.findExact("boot_a"))
    }

    @Test fun twoCanonicalDevicesClaimingSameNameAreAmbiguous() {
        val snapshot = parse(scan(node("boot_a"), node("boot_a", device = "/dev/block/sda2",
            directory = "/dev/block/bootdevice/by-name"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
        assertNotNull(snapshot.resolve("boot").error)
        assertNull(snapshot.findExact("boot_a"))
    }

    @Test fun bootAndInitBootCannotClaimTheSamePhysicalDevice() {
        val snapshot = parse(scan(node("boot_a"), node("init_boot_a"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
        assertNotNull(snapshot.resolve("boot").error)
        assertNull(snapshot.resolve("init_boot").entry)
        assertNotNull(snapshot.resolve("init_boot").error)
    }

    @Test fun oppositeBootSlotsCannotClaimTheSamePhysicalDevice() {
        val snapshot = parse(scan(node("boot_a"), node("boot_b"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
        assertNotNull(snapshot.resolve("boot").error)
    }

    @Test fun unsuffixedAliasToTheCurrentSlotRemainsAValidSamePartitionAlias() {
        val snapshot = parse(scan(node("boot"), node("boot_a"),
            node("boot_b", device = "/dev/block/sda2"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").error)
        assertEquals("boot_a", snapshot.resolve("boot").entry?.name)
        assertEquals("/dev/block/sda1", snapshot.resolve("boot").entry?.canonicalPath)
    }

    @Test fun unknownCapacityIsVisibleButCannotResolveToAnOperationTarget() {
        val snapshot = parse(scan(node("boot_a", bytes = 0), suffix = "_a"))
        assertEquals(0L, snapshot.entries.single().sizeBytes)
        assertNull(snapshot.resolve("boot").entry)
        assertNotNull(snapshot.resolve("boot").error)
    }

    @Test fun contradictoryCapacityAcrossAliasesBlocksTarget() {
        val snapshot = parse(scan(node("boot_a"), node("boot_a", directory = "/dev/block/bootdevice/by-name",
            bytes = bootBytes / 2), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
    }

    @Test fun readonlyBootRemainsAvailableForBackupAndItsStatusIsPreserved() {
        val snapshot = parse(scan(node("boot", readOnly = "1")))
        assertEquals(true, snapshot.resolve("boot").entry?.readOnly)
        assertEquals(false, snapshot.resolve("boot").entry?.logical)
    }

    @Test fun unknownReadOnlyStatusIsNotSilentlyClaimedWritable() {
        val snapshot = parse(scan(node("boot", readOnly = "?")))
        assertNotNull(snapshot.resolve("boot").entry)
        assertNull(snapshot.resolve("boot").entry?.readOnly)
    }

    @Test fun knownReadOnlyEvidenceIsPreservedWhenAnotherAliasReportsUnknown() {
        val snapshot = parse(scan(node("boot_a", readOnly = "?"), node("boot_a",
            directory = "/dev/block/bootdevice/by-name", readOnly = "1"), suffix = "_a"))
        assertEquals(true, snapshot.resolve("boot").entry?.readOnly)
    }

    @Test fun contradictoryReadOnlyStatusAcrossAliasesBlocksTarget() {
        val snapshot = parse(scan(node("boot_a", readOnly = "0"), node("boot_a",
            directory = "/dev/block/bootdevice/by-name", readOnly = "1"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
    }

    @Test fun dynamicSystemMappingsAreInventoriedButNeverExposedAsFlashTargets() {
        val system = node("system_a", device = "/dev/block/dm-0", directory = "/dev/block/mapper",
            bytes = 2L * 1024 * 1024 * 1024, readOnly = "1")
        val snapshot = parse(scan(node("boot_a"), node("super", device = "/dev/block/sda2"), system,
            suffix = "_a", virtualAb = "true"))
        assertEquals(true, snapshot.dynamicPartitions)
        assertEquals(true, snapshot.virtualAb)
        assertEquals(true, snapshot.findExact("system_a")?.logical)
        for (partition in listOf("system", "system_a", "super", "vendor", "product", "userdata", "vbmeta")) {
            assertNull(partition, snapshot.resolve(partition).entry)
        }
        assertNotNull(snapshot.resolve("boot").entry)
    }

    @Test fun dmNodesAreDetectedEvenWithoutMapperDirectoryAliases() {
        val snapshot = parse(scan(node("boot"), "B\tvendor\t/dev/block/dm-3\t/dev/block/dm-3\t1024\t1"))
        assertEquals(true, snapshot.dynamicPartitions)
        assertEquals(true, snapshot.findExact("vendor")?.logical)
    }

    @Test fun aBootAliasToDeviceMapperCannotBecomeAPhysicalBootTarget() {
        val snapshot = parse(scan(node("boot_a", device = "/dev/block/dm-1"), suffix = "_a"))
        assertNull(snapshot.resolve("boot").entry)
        assertEquals(true, snapshot.findExact("boot_a")?.logical)
    }

    @Test fun superPresenceAloneDoesNotClaimDynamicSupportIsConfirmed() {
        val snapshot = parse(scan(node("boot"), node("super", device = "/dev/block/sda2")))
        assertNull(snapshot.dynamicPartitions)
        assertNull(snapshot.virtualAb)
    }

    @Test fun explicitDynamicAndRetrofitPropertiesAreRecognizedWithoutMappedSystem() {
        assertEquals(false, parse(scan(node("boot"), dynamic = "0", virtualAb = "false")).dynamicPartitions)
        assertEquals(true, parse(scan(node("boot"), dynamic = "true")).dynamicPartitions)
        assertEquals(true, parse(scan(node("boot"), retrofit = "1")).dynamicPartitions)
        assertEquals(false, parse(scan(node("boot"), virtualAb = "false")).virtualAb)
    }

    @Test fun backupOnlyPartitionsCanUseUnslottedNamesOnAbWhileBootCannot() {
        val snapshot = parse(scan(node("boot_a"), node("persist", device = "/dev/block/sda2"),
            node("modem", device = "/dev/block/sda3"), suffix = "_a"))
        assertEquals("persist", snapshot.resolve("persist").entry?.name)
        assertEquals("modem", snapshot.resolve("modem").entry?.name)
        assertTrue(PartitionLayout.matchesDevice("persist", "_a", "/dev/block/bootdevice/by-name/persist"))
        assertFalse(PartitionLayout.matchesDevice("boot", "_a", "/dev/block/bootdevice/by-name/boot"))
    }

    @Test fun anAmbiguousSlottedBackupDoesNotFallBackToAnUnslottedAlias() {
        val snapshot = parse(scan(node("boot_a"), node("persist_a", device = "/dev/block/sda2"),
            node("persist_a", device = "/dev/block/sda3", directory = "/dev/block/bootdevice/by-name"),
            node("persist", device = "/dev/block/sda4"), suffix = "_a"))
        assertNull(snapshot.resolve("persist").entry)
    }

    @Test fun partialOutputAndFailedCommandsCannotReportASingleSlotDevice() {
        val complete = scan(node("boot"))
        for (output in listOf("", complete.substringBefore("HUI_PARTITIONS_END"), complete.substringAfter('\n'))) {
            val snapshot = parse(output)
            assertNull(snapshot.slot)
            assertNotNull(snapshot.error)
            assertTrue(snapshot.entries.isEmpty())
        }
        val commandFailed = PartitionLayout.parse(complete, commandOk = false)
        assertNull(commandFailed.slot)
        assertNotNull(commandFailed.error)
    }

    @Test fun missingAndDuplicatePropertiesInvalidateTheScan() {
        val complete = scan(node("boot"))
        for (output in listOf(
            complete.replace("P\tro.boot.slot\t\n", ""),
            complete.replace("P\tro.boot.slot\t\n", "P\tro.boot.slot\t\nP\tro.boot.slot\t\n"),
            complete.replace("Q\tro.boot.slot\t\n", ""),
            complete.replace("HUI_PARTITIONS_END", "P\tro.unrecognized\t1\nHUI_PARTITIONS_END")
        )) {
            assertNotNull(parse(output).error)
            assertNull(parse(output).resolve("boot").entry)
        }
    }

    @Test fun invalidNodePathsCapacitiesAndReadOnlyValuesFailClosed() {
        val invalidNodes = listOf(
            "B\tboot\t/tmp/boot\t/dev/block/sda1\t1024\t0",
            "B\tboot\t/dev/block/by-name/boot\t/tmp/sda1\t1024\t0",
            "B\tboot\t/dev/block/by-name/init_boot\t/dev/block/sda1\t1024\t0",
            "B\tboot\t/dev/block/by-name/boot\t/dev/block/../sda1\t1024\t0",
            "B\tboot\t/dev/block/by-name/boot\t/dev/block/sda1\t-1\t0",
            "B\tboot\t/dev/block/by-name/boot\t/dev/block/sda1\t9223372036854775808\t0",
            "B\tboot\t/dev/block/by-name/boot\t/dev/block/sda1\t1024\twritable",
            "B\tboot\t/dev/block/by-name/boot\t/dev/block/sda1\t1024",
            "error: permission denied"
        )
        for (row in invalidNodes) {
            val snapshot = parse(scan(row))
            assertNotNull(row, snapshot.error)
            assertTrue(snapshot.entries.isEmpty())
            assertNull(snapshot.resolve("boot").entry)
        }
    }

    @Test fun sameAliasChangingDuringScanIsRejectedInsteadOfDeduplicated() {
        val snapshot = parse(scan(node("boot_a"), node("boot_a", device = "/dev/block/sda2"), suffix = "_a"))
        assertNotNull(snapshot.error)
        assertTrue(snapshot.entries.isEmpty())
    }

    @Test fun identicalRowsFromAliasEnumerationMayBeDeduplicated() {
        val snapshot = parse(scan(node("boot"), node("boot")))
        assertNull(snapshot.error)
        assertEquals(1, snapshot.entries.size)
    }

    @Test fun unrelatedOemAndVerityNamesDoNotBreakTheInventory() {
        val snapshot = parse(scan(node("boot"), node("APD", device = "/dev/block/sda2"),
            node("system-verity", device = "/dev/block/dm-0", directory = "/dev/block/mapper")))
        assertNull(snapshot.error)
        assertEquals(3, snapshot.entries.size)
        assertNull(snapshot.resolve("APD").entry)
        assertNull(snapshot.resolve("system-verity").entry)
    }

    @Test fun emptyInventoryDoesNotProveASingleSlotDevice() {
        val snapshot = parse(scan())
        assertNull(snapshot.slot)
        assertNotNull(snapshot.error)
    }

    @Test fun aliasValidationAllowsOnlyRecognizedDeviceDirectoriesWithoutTraversal() {
        for (path in listOf("/dev/block/by-name/boot_a", "/dev/block/bootdevice/by-name/boot_a",
            "/dev/block/platform/soc/1d84000.ufshc/by-name/boot_a")) {
            assertTrue(path, PartitionLayout.approvedAlias(path))
        }
        for (path in listOf("/dev/block/mapper/boot_a", "/dev/block/sda1", "/tmp/by-name/boot_a",
            "/dev/block/by-name/../boot_a", "/dev/block/platform/../by-name/boot_a",
            "/dev/block/platform/./by-name/boot_a", "/dev/block/by-name/boot_a/child",
            "/dev/block/by-name/boot_a;reboot", "/dev/block/by-name/boot_a\n", "/dev/block//by-name/boot_a")) {
            assertFalse(path, PartitionLayout.approvedAlias(path))
        }
        assertFalse(PartitionLayout.matchesDevice("super", "_a", "/dev/block/by-name/super_a"))
        assertFalse(PartitionLayout.matchesDevice("boot", "_c", "/dev/block/by-name/boot_c"))
        assertFalse(PartitionLayout.matchesDevice("boot", "_a", "/dev/block/by-name/boot_b"))
    }
}
