package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

/**
 * 内核级 Root 管理器身份契约的回归测试。
 *
 * 改造前项目没有任何针对 KernelPatch 通道的单元测试。这组测试锁定
 * 「当前跑的是谁修补的内核」这一一等状态，防止 UI 文案再次把辅助器
 * 形态包装成独立管理器，或把管理器形态弱化成普通 Root 状态工具箱。
 */
class KernelPatchRootManagerTest {

    @Test fun derivedSuperKeyIsStableBoundedAndDomainSeparated() {
        val a = KernelPatchIdentity.derive("CorrectHorseBatteryStaple")
        val b = KernelPatchIdentity.derive("CorrectHorseBatteryStaple")
        assertEquals(a, b)
        assertTrue(KernelPatchIdentity.isDerived(a))
        assertTrue(a.startsWith(KernelPatchIdentity.PREFIX))
        assertEquals(KernelPatchIdentity.PREFIX.length + 24, a.length)
        assertTrue(a.matches(Regex("[A-Za-z0-9_.-]+")))
        assertNotEquals(a, KernelPatchIdentity.derive("another-superkey"))
        assertNotEquals(a, "CorrectHorseBatteryStaple")
    }

    @Test fun modeOfMapsKeysToTheThreeRuntimeIdentities() {
        val derived = KernelPatchIdentity.derive("my-super-key")
        assertEquals(KernelPatchMode.OFFLINE, KernelPatchIdentity.modeOf(null))
        assertEquals(KernelPatchMode.MANAGER, KernelPatchIdentity.modeOf(derived))
        assertEquals(KernelPatchMode.COMPANION, KernelPatchIdentity.modeOf("external-apatch-key"))
        assertEquals(KernelPatchMode.COMPANION, KernelPatchIdentity.modeOf("my-super-key"))
    }

    @Test fun managerIsTheOnlyFullRootManagerIdentity() {
        assertTrue(KernelPatchMode.MANAGER.isManager)
        assertTrue(KernelPatchMode.MANAGER.isActive)
        assertFalse(KernelPatchMode.COMPANION.isManager)
        assertTrue(KernelPatchMode.COMPANION.isActive)
        assertFalse(KernelPatchMode.OFFLINE.isManager)
        assertFalse(KernelPatchMode.OFFLINE.isActive)
    }

    @Test fun publicLabelsStateTheRealIdentityWithoutDisguise() {
        assertTrue(KernelPatchMode.MANAGER.publicLabel.contains("内核级 Root 管理器"))
        assertTrue(KernelPatchMode.MANAGER.publicBanner.contains("内核级 Root"))
        assertTrue(KernelPatchMode.COMPANION.publicLabel.contains("辅助器"))
        assertFalse(KernelPatchMode.COMPANION.publicLabel.contains("内核级 Root 管理器"))
        assertTrue(KernelPatchMode.COMPANION.publicBanner.contains("外部内核"))
        assertTrue(KernelPatchMode.COMPANION.publicBanner.contains("辅助器"))
        assertTrue(KernelPatchMode.OFFLINE.publicBanner.contains("内核级 Root"))
    }

    @Test fun bannersExplainWhereRootComesFrom() {
        assertTrue(KernelPatchMode.MANAGER.banner.contains("本应用修补并刷入"))
        assertTrue(KernelPatchMode.COMPANION.banner.contains("外部管理器修补"))
        listOf(KernelPatchMode.MANAGER, KernelPatchMode.COMPANION, KernelPatchMode.OFFLINE).forEach {
            assertTrue(it.publicBanner.isNotBlank())
            assertTrue(it.short.isNotBlank())
        }
    }
}
