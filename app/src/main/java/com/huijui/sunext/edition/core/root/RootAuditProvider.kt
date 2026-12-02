package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🚀 Root 审计数据提供者
 *
 * 数据来源：读取有限窗口的 logcat Root 请求/决策事件。
 * 本地授权缓存不是审计事件，不会伪装为最近发生的授权请求。
 *
 * 为什么不解析管理器私有数据库：
 *   - Magisk magisk.db schema 在 27.x 改过多次
 *   - KernelSU / APatch 日志格式不统一
 *   - logcat 是唯一所有管理器共用的 stdout 通道
 *
 * 设计原则：
 *   - 只读（不修改任何管理器状态）
 *   - 正则宽松匹配（各种管理器的日志格式差异大）
 *   - 时间倒序（最新在前）
 */
object RootAuditProvider {

    data class AuditEntry(
        val timestamp: Long,           // 毫秒
        val packageName: String,       // 请求 Root 的包名
        val appName: String,           // 应用名（能查到就填，查不到用包名）
        val uid: Int,                  // UID（未知填 -1）
        val granted: Boolean?,         // true=已授权，false=已拒绝，null=只观察到请求
        val source: String,            // 来源（HUI/KSU/Magisk/logcat）
        val rawLog: String             // 原始日志行
    )

    data class AuditReport(
        val entries: List<AuditEntry>,
        val managerName: String,       // 当前管理器
        val totalRequests: Int,        // 本次拉取的总条数
        val dataSource: String,        // "logcat" / "unavailable"
        val logcatAvailable: Boolean   // logcat 通道是否可用；空结果仍是有效的无事件窗口
    )

    /**
     * 拉取最近 50 条 su 审计日志
     *
     * @param maxLines 最多返回多少条（默认 50，防止 UI 卡顿）
     */
    suspend fun fetchRecentAudits(maxLines: Int = 50): AuditReport = withContext(Dispatchers.IO) {
        val manager = RootManagerDetector.detect()
        val managerName = manager.shortName

        // ===== 1. 先拉 logcat =====
        val limit = maxLines.coerceIn(1, 300)
        val logcatCmd = """
            command -v logcat >/dev/null 2>&1 || exit 127
            entries=$(logcat -d -t 300 2>&1) || exit $?
            printf '%s\n' "${'$'}entries" | grep -iE "su:|request.*root|root.*request|grant.*root|root.*grant|superuser|huijui" | tail -n $limit
        """.trimIndent()

        val logcatResult = HuijuiShell.exec(logcatCmd, useCache = false, timeoutMs = 5000L)
        val logcatAvailable = logcatResult.isSuccess && logcatResult.outputComplete

        // A log window is an event source. A persisted allow-list is not an event and
        // must never be rendered as a fabricated "recent request": it may be stale,
        // may belong to another backend, and cannot establish a current decision.
        val parsed = if (logcatAvailable) {
            logcatResult.out.mapNotNull { parseLogLine(it, managerName) }
                // logcat is normally oldest→newest; show the newest event first.
                .asReversed().take(limit)
        } else emptyList()

        AuditReport(
            entries = parsed,
            managerName = managerName,
            totalRequests = parsed.size,
            dataSource = if (logcatAvailable) "logcat" else "logcat 不可用",
            logcatAvailable = logcatAvailable
        )
    }

    /**
     * 解析单行 logcat
     *
     * 支持的格式（宽松匹配）：
     *   - "granted su to uid 10123 (com.xxx.app)"
     *   - "su: request from uid 10123 (com.xxx.app)"
     *   - "ksu: su granted to com.xxx.app"
     *   - "magisk: com.xxx.app granted root"
     *   - "huijui: grant uid=10123 pkg=com.xxx.app"
     */
    internal fun parseLogLine(line: String, managerName: String): AuditEntry? {
        if (line.isBlank()) return null
        // Tags can themselves be package names. Only the message identifies the requester.
        val message = line.replaceFirst(
            Regex("""^\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}\s+\d+\s+\d+\s+[VDIWEFAS]\s+[^:]+:\s*"""), ""
        )
        val lower = message.lowercase()
        if (listOf("su:", "superuser", "grant", "root", "allow", "deny", "reject", "refus")
                .none { line.contains(it, ignoreCase = true) }) return null

        // 抓包名（Android 包名格式：com.xxx.yyy）
        val pkgRegex = Regex("([a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)+)")
        val pkgMatch = pkgRegex.find(message) ?: return null
        val packageName = pkgMatch.value

        // 抓 UID
        val uidRegex = Regex("uid[=: ]\\s*(\\d+)", RegexOption.IGNORE_CASE)
        val uid = uidRegex.find(message)?.groupValues?.get(1)?.toIntOrNull() ?: -1

        // Package words and a question ("allowed?") are not backend decisions.
        // Past-tense outcomes are explicit; bare verbs are accepted only in the
        // compact backend form "grant uid=... pkg=...", never "grant request".
        val decision = pkgRegex.replace(lower, " ")
        val compactTarget = """\s+(?:(?:root|su)\s+(?:(?:to|for)\s+)?)?(?:uid\s*[=: ]\s*\d+\b|(?:pkg|package)\s*[=:])"""
        val denied = Regex("""\b(denied|rejected|refused)\b|\bnot\s+(granted|allowed)\b|(?:^|:\s*)(?:deny|reject|refuse)$compactTarget""")
            .containsMatchIn(decision)
        val allowed = Regex("""\b(granted|allowed)\b|(?:^|:\s*)(?:grant|allow)$compactTarget""")
            .containsMatchIn(decision)
        val granted = when {
            '?' in decision || '？' in decision -> null
            denied -> false
            allowed -> true
            else -> null
        }

        // 抓时间（logcat 格式：MM-DD HH:MM:SS.mmm PID TID LEVEL TAG: msg）
        val timeRegex = Regex("^(\\d{2})-(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})")
        val timestamp = timeRegex.find(line)?.let { m ->
            try {
                val month = m.groupValues[1].toInt()
                val day = m.groupValues[2].toInt()
                val hour = m.groupValues[3].toInt()
                val minute = m.groupValues[4].toInt()
                val second = m.groupValues[5].toInt()
                val millis = m.groupValues[6].toInt()
                // 用当前年份补全（logcat 不打印年份）
                val cal = java.util.Calendar.getInstance()
                cal.set(java.util.Calendar.MONTH, month - 1)
                cal.set(java.util.Calendar.DAY_OF_MONTH, day)
                cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
                cal.set(java.util.Calendar.MINUTE, minute)
                cal.set(java.util.Calendar.SECOND, second)
                cal.set(java.util.Calendar.MILLISECOND, millis)
                cal.timeInMillis
            } catch (_: Exception) {
                0L
            }
        } ?: 0L

        return AuditEntry(
            timestamp = timestamp,
            packageName = packageName,
            appName = packageName,
            uid = uid,
            granted = granted,
            source = managerName,
            rawLog = line
        )
    }

}
