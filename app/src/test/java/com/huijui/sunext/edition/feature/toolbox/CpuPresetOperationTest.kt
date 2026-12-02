package com.huijui.sunext.edition.feature.toolbox

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CpuPresetOperationTest {
    @Test fun rootDenialStopsBeforeWritingGovernorAndNeverReportsSuccess() = runBlocking {
        var governorCalls = 0
        assertFalse(applyCpuPreset(true, "performance", { false }, { governorCalls++; true }))
        assertEquals(0, governorCalls)
    }

    @Test fun partialFailureCannotBeReportedAsCompletedPreset() = runBlocking {
        val calls = mutableListOf<String>()
        assertFalse(applyCpuPreset(false, "powersave", { calls += "mode:$it"; true }, { calls += "governor:$it"; false }))
        assertEquals(listOf("mode:false", "governor:powersave"), calls)
    }

    @Test fun successRequiresBothBackendChangesInOrder() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(applyCpuPreset(false, "schedutil", { calls += "mode:$it"; true }, { calls += "governor:$it"; true }))
        assertEquals(listOf("mode:false", "governor:schedutil"), calls)
    }

    @Test fun cancellationDoesNotContinueWithSecondWrite() {
        var governorCalled = false
        assertThrows(CancellationException::class.java) {
            runBlocking { applyCpuPreset(true, "performance", { throw CancellationException("cancelled") }, { governorCalled = true; true }) }
        }
        assertFalse(governorCalled)
    }
}
