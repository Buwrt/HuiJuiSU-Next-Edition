package com.huijui.sunext.edition.core.root

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class KernelCompatibilityTest {
    @Test fun upgradedAndroidUsesKernelMarker() {
        assertEquals("android12-5.10", KernelVersionMatcher.matchKmi("5.10.209-android12-9-g123", "aarch64")?.branch)
        assertEquals("android16-6.12", KernelVersionMatcher.matchKmi("6.12.52-android16-0-g123", "arm64")?.branch)
        assertEquals("android17-6.18", KernelVersionMatcher.matchKmi("6.18.8-android17-0-g123", "arm64")?.branch)
    }
    @Test fun unknownKernelNeverGuessesUserspaceOrArchitecture() {
        assertNull(KernelVersionMatcher.matchKmi("6.12.52-custom", "arm64"))
        assertNull(KernelVersionMatcher.matchKmi("6.6.1-android14-0", "arm64"))
        assertNull(KernelVersionMatcher.matchKmi("6.12.52-android16-0", "x86_64"))
        assertNull(KernelVersionMatcher.matchKmi("invalid android16", "arm64"))
    }
    @Test fun canonicalAssetNamesCoverEveryDeclaredBranch() {
        assertEquals(8, KernelVersionMatcher.supportedBranches().size)
        assertEquals("hui_android14_5.15.ko", KernelVersionMatcher.assetName("android14-5.15"))
    }
    @Test fun matchingMajorMinorAloneIsInsufficient() {
        assertFalse(HuiModuleMetadata.isCompatible("6.12.52 SMP preempt modversions aarch64", "6.12.69-android16-0"))
        assertFalse(HuiModuleMetadata.isCompatible(null, "6.12.52"))
        assertFalse(HuiModuleMetadata.isCompatible("6.12.52", ""))
        assertTrue(HuiModuleMetadata.isCompatible("6.12.52-android16-0 SMP preempt", "6.12.52-android16-0"))
    }
    @Test fun metadataMustComeFromArm64RelocatableElfModinfo() {
        val valid = elf()
        val result = HuiModuleMetadata.read(valid)
        assertEquals("6.12.52 SMP", result?.vermagic)
        assertEquals("hui_all", result?.moduleName)
        assertEquals("1", result?.protocol)
        assertNull(HuiModuleMetadata.read("vermagic=6.12.52 name=hui_all".toByteArray()))
        assertNull(HuiModuleMetadata.read(valid.copyOf(100)))
        val wrongArch = valid.copyOf().also { it[18] = 62 }
        assertNull(HuiModuleMetadata.read(wrongArch))
        val executable = valid.copyOf().also { it[16] = 2 }
        assertNull(HuiModuleMetadata.read(executable))
    }
    @Test fun rejectsSectionOffsetOverflow() {
        val malformed = elf()
        ByteBuffer.wrap(malformed).order(ByteOrder.LITTLE_ENDIAN).putLong(40, Long.MAX_VALUE)
        assertNull(HuiModuleMetadata.read(malformed))
    }
    @Test fun importedModuleNeedsOurProtocolAndKernelIdentity() {
        assertTrue(ImportedKoStore.validIdentity(HuiModuleMetadata.Info("4.4.302-vendor", "hui_all", "1", "device-sagit")))
        assertFalse(ImportedKoStore.validIdentity(HuiModuleMetadata.Info("4.4.302-vendor", "renamed", "1")))
        assertFalse(ImportedKoStore.validIdentity(HuiModuleMetadata.Info("6.12.52", "hui_all", null)))
        assertFalse(ImportedKoStore.validIdentity(HuiModuleMetadata.Info("6.12.52", "hui_all", "2")))
    }
    @Test fun heartbeatRequiresVersionedProtocolAndTheRunningKernel() {
        val heartbeat = "STATUS: OK\nMODE: HUI\nPROTOCOL: 1\nKERNEL_RELEASE: 6.12.52-vendor\n"
        assertTrue(HuijuiGodLoader.matchesHeartbeat(heartbeat, "6.12.52-vendor"))
        assertFalse(HuijuiGodLoader.matchesHeartbeat("STATUS: OK", "6.12.52-vendor"))
        assertFalse(HuijuiGodLoader.matchesHeartbeat(heartbeat, "6.12.53-vendor"))
        assertFalse(HuijuiGodLoader.matchesHeartbeat(heartbeat.replace("PROTOCOL: 1", "PROTOCOL: 2"), "6.12.52-vendor"))
        assertFalse(HuijuiGodLoader.matchesHeartbeat(heartbeat + "PROTOCOL: 1", "6.12.52-vendor"))
    }
    private fun elf(): ByteArray {
        val names = "\u0000.shstrtab\u0000.modinfo\u0000".toByteArray()
        val info = "vermagic=6.12.52 SMP\u0000name=hui_all\u0000hui_protocol=1\u0000".toByteArray()
        val data = ByteArray(400 + info.size)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        b.put(byteArrayOf(127, 69, 76, 70, 2, 1, 1))
        b.putShort(16, 1); b.putShort(18, 183); b.putLong(40, 64)
        b.putShort(58, 64); b.putShort(60, 3); b.putShort(62, 1)
        b.putInt(128, 1); b.putLong(152, 300); b.putLong(160, names.size.toLong())
        b.putInt(192, 11); b.putLong(216, 400); b.putLong(224, info.size.toLong())
        names.copyInto(data, 300); info.copyInto(data, 400)
        return data
    }
}
