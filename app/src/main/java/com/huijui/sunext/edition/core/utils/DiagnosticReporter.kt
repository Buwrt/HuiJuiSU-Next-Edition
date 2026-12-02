package com.huijui.sunext.edition.core.utils

import android.content.Context
import android.os.Build
import com.huijui.sunext.edition.AppIdentity
import com.huijui.sunext.edition.core.root.DeviceInfoProvider
import com.huijui.sunext.edition.core.root.HuijuiShell
import com.huijui.sunext.edition.core.root.ModuleManager
import com.huijui.sunext.edition.core.root.RootStatusRepository
import com.huijui.sunext.edition.core.root.HuiRootStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断报告。
 *
 * 用户遇到问题时（模块装不上、Root 掉了、刷机失败），最需要的是把现场一次性
 * 说清楚。此前这些信息散落在六七个页面里，只能靠用户手动截图。
 *
 * 这里汇总成一段纯文本，通过系统分享面板发出去 —— 不写外部存储、不需要任何权限。
 */
object DiagnosticReporter {

    /** User-requested local report: no shell, Root probe, module scan or network work. */
    suspend fun buildLocal(context: Context): String = withContext(Dispatchers.IO) {
        val report = buildString {
            appendLine("${AppIdentity.NAME} 本地诊断报告")
            appendLine("作者: ${AppIdentity.AUTHOR}")
            appendLine("生成时间: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
            appendLine("范围: 应用版本、系统静态信息、最近 Root 观察缓存、应用私有崩溃日志")
            appendLine("常见令牌、账号和用户文件路径会自动遮盖；分享前请检查预览。")
            appendLine("=".repeat(46))
            appendLine()
            appendLine("[应用]")
            try {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                appendLine("版本: ${info.versionName ?: "?"}")
                appendLine("包名: ${context.packageName}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                appendLine("读取包信息失败: ${failure.message}")
            }
            appendLine()
            appendLine("[系统]")
            appendLine("品牌/型号: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("内核: ${System.getProperty("os.version") ?: "?"}")
            appendLine()

            appendLine("[最近 Root 观察（缓存，不是实时验证）]")
            val health = RootStatusRepository.probeHealth.value
            val status = RootStatusRepository.status.value
            val now = android.os.SystemClock.elapsedRealtime()
            appendLine("观察结果: ${health.outcome}")
            val age = health.checkedAtElapsedMs?.takeIf { now >= it }?.let { (now - it) / 1_000L }
            appendLine("观察距今: " + (age?.let { "$it 秒" } ?: "尚无有效记录"))
            appendLine("详情: " + health.detail)
            appendLine("状态: " + status::class.simpleName)
            appendLine("本报告只引用已有状态，不执行新的 Root 探测。")
            appendLine()
            appendLine("[最近崩溃]")
            try {
                appendLine(CrashHandler.readRecent(context))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                appendLine("读取失败: ${failure.message}")
            }
        }
        DiagnosticRedactor.redact(report)
    }

    suspend fun build(context: Context): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        fun line(s: String = "") = sb.append(s).append('\n')

        line("${AppIdentity.NAME} 诊断报告")
        line("生成时间: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
        line("=".repeat(46))
        line()

        // ── 应用 ──
        line("[应用]")
        diagnosticAttempt {
            val pm = context.packageManager
            val pi = pm.getPackageInfo(context.packageName, 0)
            line("版本: " + (pi.versionName ?: "?"))
            line("包名: " + context.packageName)
            line("构建: " + (pi.applicationInfo?.let { "debug=" + ((it.flags and 2) != 0) } ?: "?"))
        }.onFailure { line("读取包信息失败: " + it.message) }
        line()

        // ── 系统 ──
        line("[系统]")
        line("品牌/型号: " + Build.MANUFACTURER + " " + Build.MODEL)
        line("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
        line("ROM: " + (AppSettings.osMajorVersion.ifBlank { "未知" }))
        line("指纹: " + Build.FINGERPRINT)
        line("内核: " + diagnosticAttempt { System.getProperty("os.version") }.getOrDefault("?"))
        line("SELinux: " + huijuiExec("getenforce"))
        line("ABI: " + Build.SUPPORTED_ABIS.joinToString(", "))
        line()

        // ── Root ──
        line("[Root]")
        line("Root 命令验证: " + diagnosticAttempt {
            when (RootStatusRepository.refresh()) {
                is HuiRootStatus.Working -> "已确认可用"
                HuiRootStatus.NotRooted -> "未取得 Root"
                is HuiRootStatus.Locked -> "环境已锁定"
                HuiRootStatus.Unknown -> "待确认"
            }
        }.getOrDefault("检查失败，状态待确认"))
        diagnosticAttempt {
            val st = RootStatusRepository.status.value
            line("状态: " + st::class.simpleName + " -> " + st.toString().take(200))
        }.onFailure { line("读取 Root 状态失败: " + it.message) }
        line("用户态看 /dev/huijui: " + File("/dev/huijui").exists())
        line("用户态看 /data/adb/huijui: " + File("/data/adb/huijui").exists())
        line()

        // ── 模块 ──
        line("[模块]")
        diagnosticAttempt {
            val mods = ModuleManager.scanModules()
            line("数量: " + mods.size)
            mods.forEach { line("  - " + it.name + " v" + it.version + " (" + it.author + ") " + if (it.isEnabled) "启用" else "停用") }
        }.onFailure { line("扫描模块失败: " + it.message) }
        line()

        // ── 设备信息（合并一次 exec）──
        line("[设备信息]")
        diagnosticAttempt {
            val d = DeviceInfoProvider.get(forceRefresh = true)
            line("brand=" + d.brand + " model=" + d.model + " kernel=" + d.kernelVer + " selinux=" + d.selinux)
        }.onFailure { line("批量读取失败: " + it.message) }
        line()

        // ── 崩溃日志 ──
        line("[最近崩溃]")
        diagnosticAttempt {
            line(CrashHandler.readRecent(context, maxChars = 3000))
        }.onFailure { line("读取失败: " + it.message) }

        DiagnosticRedactor.redact(sb.toString())
    }

    private suspend fun huijuiExec(cmd: String): String =
        diagnosticAttempt { HuijuiShell.exec(cmd).out.joinToString(" ").trim() }.getOrDefault("?").ifBlank { "?" }
}
