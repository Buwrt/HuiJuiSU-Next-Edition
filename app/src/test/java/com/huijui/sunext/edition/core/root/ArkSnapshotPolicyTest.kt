package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class ArkSnapshotPolicyTest {
    private val name = "ark_20261127_021500.huiark"
    private val path = "${ArkSnapshotPolicy.DIRECTORY}/$name"

    @Test fun onlyAnExactHistoryFileIsManageable() {
        assertTrue(ArkSnapshotPolicy.isManagedPath(path))
        listOf(
            "/data/adb/modules/$name",
            "${ArkSnapshotPolicy.DIRECTORY}/../$name",
            "${ArkSnapshotPolicy.DIRECTORY}/nested/$name",
            "$path/other",
            "$path\n",
            "$path' ; reboot",
            "${ArkSnapshotPolicy.DIRECTORY}/ark_other.huiark",
            "${ArkSnapshotPolicy.DIRECTORY}//$name"
        ).forEach { assertFalse(it, ArkSnapshotPolicy.isManagedPath(it)) }
    }

    @Test fun inventoryAcceptsOnlyCompleteNonNegativeBoundedSizeRecords() {
        val entries = ArkSnapshotPolicy.parseInventory(listOf(
            "$name\t1048576",
            "$name\t1048576",
            "ark_20261126_235959.huiark\t0",
            "ark_20261125_100000.huiark\t-1",
            "ark_20261124_100000.huiark\t999999999999999999999999",
            "../$name\t1",
            "$name\t1\textra",
            "$name",
            "huijui_next_prefs.xml\t123"
        ))
        assertEquals(listOf(
            ArkSnapshotPolicy.InventoryEntry(name, 1048576),
            ArkSnapshotPolicy.InventoryEntry("ark_20261126_235959.huiark", 0)
        ), entries)
    }
}
