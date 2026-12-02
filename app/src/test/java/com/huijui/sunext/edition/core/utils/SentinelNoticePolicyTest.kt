package com.huijui.sunext.edition.core.utils

import com.huijui.sunext.edition.core.root.CheatSentinel
import org.junit.Assert.*
import org.junit.Test

class SentinelNoticePolicyTest {
    private fun report(
        verdict: CheatSentinel.Verdict = CheatSentinel.Verdict.GUILTY,
        target: String? = "com.example.risk"
    ) = CheatSentinel.Report(verdict, 9, emptyList(), target)

    @Test fun repeatedObservationsNotifyOnceUntilTheRiskClears() {
        val policy = SentinelNoticePolicy()
        assertTrue(policy.shouldNotify(report()))
        repeat(10) { assertFalse(policy.shouldNotify(report())) }
        assertFalse(policy.shouldNotify(report(CheatSentinel.Verdict.CLEAR)))
        assertTrue(policy.shouldNotify(report()))
    }

    @Test fun changedTargetNotifiesButWatchAndClearNeverDo() {
        val policy = SentinelNoticePolicy()
        assertFalse(policy.shouldNotify(report(CheatSentinel.Verdict.WATCH)))
        assertFalse(policy.shouldNotify(report(CheatSentinel.Verdict.CLEAR)))
        assertTrue(policy.shouldNotify(report(target = "com.example.one")))
        assertTrue(policy.shouldNotify(report(target = "com.example.two")))
    }

    @Test fun missingTargetStillDeduplicates() {
        val policy = SentinelNoticePolicy()
        assertTrue(policy.shouldNotify(report(target = null)))
        assertFalse(policy.shouldNotify(report(target = null)))
    }
}
