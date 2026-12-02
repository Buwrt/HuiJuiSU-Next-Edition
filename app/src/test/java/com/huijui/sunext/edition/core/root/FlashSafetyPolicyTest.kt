package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class FlashSafetyPolicyTest {
    @Test fun unknownOrLowBatteryBlocksFlashing() {
        assertNotNull(FlashSafetyPolicy.batteryError(-1))
        assertNotNull(FlashSafetyPolicy.batteryError(29))
        assertNull(FlashSafetyPolicy.batteryError(30))
        assertNull(FlashSafetyPolicy.batteryError(100))
        assertNotNull(FlashSafetyPolicy.batteryError(101))
    }

    @Test fun lockedUnknownAndContradictoryAvbStatesFailClosed() {
        assertNotNull(FlashSafetyPolicy.bootloaderError("1", "green", "locked"))
        assertNotNull(FlashSafetyPolicy.bootloaderError(null, null, null))
        assertNotNull(FlashSafetyPolicy.bootloaderError("0", "green", "unlocked"))
        assertNull(FlashSafetyPolicy.bootloaderError("0", "orange", "unlocked"))
        assertNull(FlashSafetyPolicy.bootloaderError(null, "orange", null))
    }

    @Test fun uncheckableOrMismatchedKernelNeverPasses() {
        assertNotNull(FlashSafetyPolicy.kernelError(canCheck = false, matched = false))
        assertNotNull(FlashSafetyPolicy.kernelError(canCheck = true, matched = false))
        assertNull(FlashSafetyPolicy.kernelError(canCheck = true, matched = true))
    }

    @Test fun deviceSpecificBootImagesRequireIdentityEvidence() {
        assertTrue(FlashSafetyPolicy.requiresDeviceIdentity("vendor_boot"))
        assertTrue(FlashSafetyPolicy.requiresDeviceIdentity("dtbo"))
        assertFalse(FlashSafetyPolicy.requiresDeviceIdentity("boot"))
        assertFalse(FlashSafetyPolicy.requiresDeviceIdentity("init_boot"))
    }

    @Test fun kernelReleaseComparisonRequiresTheExactRelease() {
        assertTrue(GkiChecker.exactReleaseMatch("6.1.75-android14-11-gabc", "6.1.75-android14-11-gabc"))
        assertFalse(GkiChecker.exactReleaseMatch("6.1.75-android14-11-gabc", "6.1.91-android14-11-gdef"))
        assertFalse(GkiChecker.exactReleaseMatch("6.1.75-android14-11-gabc", "6.1.75-android15-1-ghi"))
        assertFalse(GkiChecker.exactReleaseMatch("", "6.1.75-android14-11-gabc"))
    }
}
