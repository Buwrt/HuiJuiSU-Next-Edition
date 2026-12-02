package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class EnvironmentPurgeTest {
    @Test fun obsoletePersistedLocksNoLongerBlockAnUpgrade() {
        assertFalse(EnvironmentPurge.isLocked())
        assertEquals("未锁定", EnvironmentPurge.remainingLockText())
    }

    @Test fun retiredCleanupDoesNotReportBackendRevocationOrOverallSuccess() {
        val result = EnvironmentPurge.unavailableResult()
        assertFalse(result.success)
        assertNull(result.logPath)
        assertEquals(
            listOf("未执行环境清理、撤销 Root 授权或锁定。请在实际 Root 后端核对并处理授权。"),
            result.steps
        )
    }
}
