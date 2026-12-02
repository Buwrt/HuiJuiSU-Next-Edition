package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class InstallIoPartitionTest {
    private fun node(name: String, canonical: String = "/dev/block/sda1", path: String = "/dev/block/by-name/$name",
        bytes: Long = 4096, logical: Boolean = false) =
        PartitionLayout.Entry(name, path, canonical, bytes, false, logical)

    private fun snapshot(vararg nodes: PartitionLayout.Entry, slot: String? = "_b", error: String? = null) =
        PartitionLayout.Snapshot(slot, nodes.toList(), null, null, error, 1L)

    @Test fun missingInitBootUsesOnlyTheConfirmedActiveBootPartition() {
        val layout = snapshot(node("boot_a", "/dev/block/sda2"), node("boot_b"))
        assertEquals("/dev/block/by-name/boot_b", InstallIo.pickPartition(listOf("init_boot_b", "boot_b"), layout))
        assertNull(InstallIo.pickPartition(listOf("boot_a"), layout))
        assertNull(InstallIo.pickPartition(listOf("boot"), layout))
    }

    @Test fun availableInitBootIsPreferredThroughItsDiscoveredAlias() {
        val alias = "/dev/block/bootdevice/by-name/init_boot_b"
        val layout = snapshot(node("boot_b"), node("init_boot_b", "/dev/block/sda2", alias))
        assertEquals(alias, InstallIo.pickPartition(listOf("init_boot_b", "boot_b"), layout))
    }

    @Test fun ambiguousOrUnusableInitBootNeverFallsBackToDifferentBootImage() {
        val boot = node("boot_b")
        val initBoot = node("init_boot_b", "/dev/block/sda2")
        val ambiguous = snapshot(boot, initBoot, node("init_boot_b", "/dev/block/sda3",
            "/dev/block/bootdevice/by-name/init_boot_b"))
        assertNull(InstallIo.pickPartition(listOf("init_boot_b", "boot_b"), ambiguous))
        assertNull(InstallIo.pickPartition(listOf("init_boot_b", "boot_b"), snapshot(boot, initBoot.copy(sizeBytes = 0))))
        assertNull(InstallIo.pickPartition(listOf("init_boot_b", "boot_b"), snapshot(boot,
            initBoot.copy(canonicalPath = "/dev/block/dm-0", logical = true))))
    }

    @Test fun unknownSlotsScanErrorsAndUnapprovedTargetsAreRejected() {
        val boot = node("boot_b")
        assertNull(InstallIo.pickPartition(listOf("boot_b"), snapshot(boot, slot = null)))
        assertNull(InstallIo.pickPartition(listOf("boot_b"), snapshot(boot, error = "scan incomplete")))
        assertNull(InstallIo.pickPartition(listOf("system_b"), snapshot(node("system_b"))))
        assertNull(InstallIo.pickPartition(listOf("boot_b; reboot"), snapshot(boot)))
    }

    @Test fun duplicateAliasesToTheSameDeviceRemainUsable() {
        val layout = snapshot(node("boot_b"), node("boot_b", path = "/dev/block/bootdevice/by-name/boot_b"))
        assertEquals("/dev/block/by-name/boot_b", InstallIo.pickPartition(listOf("boot_b"), layout))
    }
}
