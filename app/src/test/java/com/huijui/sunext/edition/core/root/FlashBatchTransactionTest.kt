package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FlashBatchTransactionTest {
    private fun steps() = listOf("dtbo", "vendor_boot", "boot").mapIndexed { index, partition ->
        FlashBatchTransaction.Step("task-$index", partition, "/dev/block/by-name/$partition", "/backup/$partition.img")
    }

    @Test fun laterFailureRollsBackCurrentAndEarlierWritesInReverseOrder() = runBlocking {
        val events = mutableListOf<String>()
        val result = FlashBatchTransaction.execute(
            steps(),
            write = { step ->
                events += "write:${step.partition}"
                if (step.partition == "vendor_boot") FlashBatchTransaction.WriteAttempt(false, "injected failure")
                else FlashBatchTransaction.WriteAttempt(true, "verified")
            },
            restore = { step ->
                events += "restore:${step.partition}"
                FlashBatchTransaction.RollbackAttempt(true, "restored")
            }
        )

        assertEquals(listOf("write:dtbo", "write:vendor_boot", "restore:vendor_boot", "restore:dtbo"), events)
        assertTrue(result[0].written && result[0].rollbackSucceeded == true)
        assertTrue(result[1].attempted && !result[1].written && result[1].rollbackSucceeded == true)
        assertFalse(result[2].attempted)
    }

    @Test fun cancellationDuringAWriteRollsBackCurrentThenCommittedPartitions() = runBlocking {
        val events = mutableListOf<String>()
        try {
            FlashBatchTransaction.execute(
                steps().take(2),
                write = { step ->
                    events += "write:${step.partition}"
                    if (step.partition == "vendor_boot") throw CancellationException("injected cancellation")
                    FlashBatchTransaction.WriteAttempt(true, "verified")
                },
                restore = { step ->
                    events += "restore:${step.partition}"
                    FlashBatchTransaction.RollbackAttempt(true, "restored")
                }
            )
            fail("Cancellation must propagate after rollback")
        } catch (_: CancellationException) { }

        assertEquals(listOf("write:dtbo", "write:vendor_boot", "restore:vendor_boot", "restore:dtbo"), events)
    }

    @Test fun rollbackFailureIsReportedAndUnattemptedPartitionsStayUntouched() = runBlocking {
        val result = FlashBatchTransaction.execute(
            steps(),
            write = { step -> FlashBatchTransaction.WriteAttempt(step.partition == "dtbo", "write") },
            restore = { FlashBatchTransaction.RollbackAttempt(false, "restore failed") }
        )

        assertEquals(false, result[0].rollbackSucceeded)
        assertEquals("restore failed", result[0].rollbackMessage)
        assertFalse(result[2].attempted)
    }
}
