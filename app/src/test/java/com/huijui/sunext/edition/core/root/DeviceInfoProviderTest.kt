package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class DeviceInfoProviderTest {
    private val fallback = DeviceInfoProvider.DeviceInfo("brand", "model", "16", "6.12", "build", "Unknown")
    @Test fun publicOutputIsParsedWithoutRootEvidence() {
        val result = parsePublicDeviceInfo("BRAND:public\nMODEL:phone\nANDROID:17\nKERNEL:6.18\nFINGERPRINT:one:two\nSELINUX:Enforcing\n", fallback)
        assertEquals("public", result.brand)
        assertEquals("phone", result.model)
        assertEquals("17", result.androidVer)
        assertEquals("6.18", result.kernelVer)
        assertEquals("one:two", result.fingerprint)
        assertEquals("Enforcing", result.selinux)
    }
    @Test fun missingOrEmptyFieldsKeepUsableBuildFallbacks() {
        assertEquals(fallback, parsePublicDeviceInfo("BRAND: \nMODEL:\nnoise\n", fallback))
    }
    @Test fun unknownOutputCannotBecomeDeviceMetadata() {
        assertEquals(fallback, parsePublicDeviceInfo("uid=0(root)\nwarning:denied\n", fallback))
    }
    @Test fun aSingleAvailableFieldDoesNotEraseOtherDetails() {
        assertEquals(fallback.copy(selinux="Permissive"), parsePublicDeviceInfo("SELINUX:Permissive\n", fallback))
    }
}
