package com.huijui.sunext.edition.core.utils

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.*

object CrashHandler : Thread.UncaughtExceptionHandler {
    private lateinit var appContext: Context
    private var defaultHandler: Thread.UncaughtExceptionHandler? = null
    private var installed = false

    @Synchronized
    fun init(context: Context) {
        // 必须幂等：Application 和 Activity 都会调，第二次进来时
        // Thread.getDefaultUncaughtExceptionHandler() 拿到的就是 CrashHandler 自己，
        // 一旦发生异常就会无限递归。
        if (installed) return
        appContext = context.applicationContext
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
        installed = true
    }

    override fun uncaughtException(t: Thread, e: Throwable) {
        try {
            val sw = BoundedDiagnosticWriter(64 * 1024)
            e.printStackTrace(PrintWriter(sw))
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            val log = "=== HUI Crash at $timestamp ===\n${sw}\n"
            
            // 应用私有目录一定可写，这是主日志
            runCatching {
                DiagnosticLogStorage.append(File(appContext.filesDir, "hui_crash.log"), log)
            }

            // /data/adb 只有 root 能写，普通进程必然失败；
            // 单独包一层 runCatching，避免它把上面的主日志一起带崩
            runCatching {
                File("/data/adb/huijuisu/crash.log").appendText(log)
            }
        } catch (_: Throwable) {
            // Logging can also fail during an OOM; the original crash must still reach Android.
        } finally {
            defaultHandler?.takeUnless { it === this }?.uncaughtException(t, e)
        }
    }

    /** Bounded local IO; callers should use Dispatchers.IO. Common secrets are masked. */
    fun readRecent(context: Context, maxChars: Int = 8000): String {
        val limit = maxChars.coerceIn(1, 64 * 1024)
        val text = DiagnosticRedactor.redact(
            DiagnosticLogStorage.readTail(File(context.filesDir, "hui_crash.log"), minOf(limit * 4, DiagnosticLogStorage.MAX_BYTES))
        )
        if (text.isBlank()) return "无记录"
        var start = (text.length - limit).coerceAtLeast(0)
        if (start > 0 && text[start].isLowSurrogate() && text[start - 1].isHighSurrogate()) start++
        return text.substring(start)
    }

    /** Only removes this app's private crash log, following explicit user confirmation. */
    fun clearLocalLog(context: Context): Boolean =
        DiagnosticLogStorage.clear(File(context.filesDir, "hui_crash.log"))
}
