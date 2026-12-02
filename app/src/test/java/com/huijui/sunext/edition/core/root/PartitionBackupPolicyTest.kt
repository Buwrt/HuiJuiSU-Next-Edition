package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class PartitionBackupPolicyTest {
    @Test fun activeAbSlotOnlyResolvesToItsExplicitPartitionName() {
        assertEquals(listOf("/dev/block/by-name/boot_a"), PartitionBackupPolicy.deviceCandidates("boot", "_a"))
        assertEquals(listOf("/dev/block/by-name/boot_b"), PartitionBackupPolicy.deviceCandidates("boot", "_b"))
        assertTrue(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/boot_a", "_a"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/boot", "_a"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/boot_b", "_a"))
    }

    @Test fun explicitlyNonAbDevicesUseOnlyTheUnsuffixedNode() {
        assertEquals(listOf("/dev/block/by-name/init_boot"), PartitionBackupPolicy.deviceCandidates("init_boot", ""))
        assertTrue(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/init_boot", ""))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/init_boot_a", ""))
    }

    @Test fun unknownSlotsDoNotResolveFlashDevices() {
        assertTrue(PartitionBackupPolicy.deviceCandidates("boot", "_c").isEmpty())
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/boot", "_c"))
    }

    @Test fun alternateByNameAliasesKeepExactSlotRestrictions() {
        val node = "/dev/block/platform/soc/1d84000.ufshc/by-name/boot_b"
        assertTrue(PartitionBackupPolicy.flashDevice(node))
        assertTrue(PartitionBackupPolicy.flashDeviceForSlot(node, "_b"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot(node, "_a"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot(node.removeSuffix("_b"), "_b"))
        assertTrue(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/bootdevice/by-name/init_boot_a", "_a"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/mapper/boot_b", "_b"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/../by-name/boot_b", "_b"))
        assertFalse(PartitionBackupPolicy.flashDeviceForSlot("/dev/block/by-name/system_b", "_b"))
    }

    @Test fun newBackupMetadataPreservesCanonicalDeviceAcrossRoundTrip() {
        val metadata = PartitionBackupPolicy.Metadata("boot", "_b",
            "/dev/block/platform/soc/1d84000.ufshc/by-name/boot_b", 65536, "a".repeat(64), "/dev/block/sda12")
        val encoded = PartitionBackupPolicy.encode(metadata)
        assertTrue(encoded.startsWith("HUI_BACKUP_V2\n"))
        assertEquals(metadata, PartitionBackupPolicy.parse(encoded))
        assertEquals("/dev/block/sda12", PartitionBackupPolicy.parse(encoded)?.canonicalPath)
    }

    @Test fun legacyBackupMetadataRemainsReadableWithoutInventingCanonicalIdentity() {
        val metadata = PartitionBackupPolicy.Metadata("init_boot", "_a", "/dev/block/by-name/init_boot_a", 4096, "b".repeat(64))
        val encoded = PartitionBackupPolicy.encode(metadata)
        assertTrue(encoded.startsWith("HUI_BACKUP_V1\n"))
        assertEquals(metadata, PartitionBackupPolicy.parse(encoded))
        assertNull(PartitionBackupPolicy.parse(encoded)?.canonicalPath)
    }

    @Test fun metadataRejectsUnsafeCanonicalPathsWrongSlotsAndMalformedVersions() {
        val metadata = PartitionBackupPolicy.Metadata("boot", "_a", "/dev/block/by-name/boot_a", 4096,
            "c".repeat(64), "/dev/block/mmcblk0p20")
        val encoded = PartitionBackupPolicy.encode(metadata)
        for (unsafe in listOf("/data/boot", "/dev/block/../block/sda1", "/dev/block/sda1\nslot=_b", "")) {
            assertTrue(runCatching { PartitionBackupPolicy.encode(metadata.copy(canonicalPath = unsafe)) }.isFailure)
        }
        assertNull(PartitionBackupPolicy.parse(encoded.replace("device=/dev/block/by-name/boot_a", "device=/dev/block/by-name/boot_b")))
        assertNull(PartitionBackupPolicy.parse(encoded.replace("canonical=/dev/block/mmcblk0p20\n", "")))
        assertNull(PartitionBackupPolicy.parse(encoded.replace("HUI_BACKUP_V2", "HUI_BACKUP_V1")))
        assertNull(PartitionBackupPolicy.parse(encoded + "canonical=/dev/block/sda1\n"))
    }
}
