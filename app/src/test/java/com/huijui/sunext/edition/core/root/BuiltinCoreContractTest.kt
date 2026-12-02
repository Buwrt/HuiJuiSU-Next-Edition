package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class BuiltinCoreContractTest {
    @Test fun builtinIdentityCannotBeAltered() {
        assertTrue(BuiltinCoreContract.validManifest("hui_core", "v2.0Plus", 1, true))
        assertFalse(BuiltinCoreContract.validManifest("hide_bundle", "v2.0Plus", 1, true))
        assertFalse(BuiltinCoreContract.validManifest("hui_core", "v1.4", 1, true))
        assertFalse(BuiltinCoreContract.validManifest("hui_core", "v2.0Plus", 0, true))
        assertFalse(BuiltinCoreContract.validManifest("hui_core", "v2.0Plus", 1, false))
    }
    @Test fun protectedCoreCannotBeManagedAsAnExternalModule() {
        assertFalse(BuiltinCoreContract.isManageableModuleId("hui_core"))
        assertFalse(BuiltinCoreContract.isManageableModuleId("hui_core_v2plus"))
        assertTrue(BuiltinCoreContract.isManageableModuleId("hide_bundle"))
        assertTrue(BuiltinCoreContract.isManageableModuleId("demo-1.2"))
        assertFalse(BuiltinCoreContract.isManageableModuleId("../hui_core"))
        assertFalse(BuiltinCoreContract.isManageableModuleId("demo;reboot"))
        assertFalse(BuiltinCoreContract.isManageableModuleId(".hidden"))
        assertFalse(BuiltinCoreContract.isManageableModuleId("x".repeat(129)))
    }
    @Test fun assetPathsAreAFixedAllowlist() {
        assertTrue(BuiltinCoreContract.validResourcePath("policy.json"))
        assertTrue(BuiltinCoreContract.validResourcePath("NOTICE.txt"))
        assertFalse(BuiltinCoreContract.validResourcePath("../policy.json"))
        assertFalse(BuiltinCoreContract.validResourcePath("service.sh"))
        assertFalse(BuiltinCoreContract.validResourcePath("keybox.xml"))
    }
    @Test fun runtimeRequiresExactProbeMarkers() {
        val result = BuiltinCoreContract.parseRuntime("""
            arbitrary uid=0(root)
            HUI_CORE_UID=2000
            HUI_CORE_ZYG=1
            HUI_CORE_LSP=0
            HUI_CORE_HMA=1
            HUI_CORE_WIFI_ADB=unknown
        """.trimIndent())
        assertFalse(result.rootConfirmed)
        assertTrue(result.zygiskInstalled)
        assertFalse(result.lsposedInstalled)
        assertTrue(result.hmaInstalled)
        assertNull(result.wirelessAdbEnabled)
    }
    @Test fun unavailableWifiStateRemainsUnknown() {
        assertNull(BuiltinCoreContract.parseRuntime("").wirelessAdbEnabled)
        assertEquals(false, BuiltinCoreContract.parseRuntime("HUI_CORE_WIFI_ADB=0").wirelessAdbEnabled)
        assertEquals(true, BuiltinCoreContract.parseRuntime("HUI_CORE_WIFI_ADB=1").wirelessAdbEnabled)
    }
    @Test fun incompleteVisibilityCannotBeAnIsolationSuccess() {
        val unknown = HuiHidingManager.HidingStatus(true, false, false, null, null, 0, null)
        assertFalse(unknown.allHidden)
        assertFalse(unknown.copy(mountVisible = false).allHidden)
        assertTrue(unknown.copy(mountVisible = false, kernelVisible = false).allHidden)
        assertFalse(unknown.copy(pathVisible = true, mountVisible = false, kernelVisible = false).allHidden)
    }

}
