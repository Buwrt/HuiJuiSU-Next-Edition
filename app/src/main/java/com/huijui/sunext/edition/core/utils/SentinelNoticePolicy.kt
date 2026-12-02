package com.huijui.sunext.edition.core.utils

import com.huijui.sunext.edition.core.root.CheatSentinel

/** Suppress repeated notices for one observation without taking any environment action. */
internal class SentinelNoticePolicy {
    private var lastTarget: String? = null

    fun shouldNotify(report: CheatSentinel.Report): Boolean {
        if (!report.isGuilty) {
            lastTarget = null
            return false
        }
        val target = report.target ?: ""
        if (lastTarget == target) return false
        lastTarget = target
        return true
    }
}
