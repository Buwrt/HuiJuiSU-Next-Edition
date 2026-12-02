package com.huijui.sunext.edition.core.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import com.huijui.sunext.edition.R
import com.huijui.sunext.edition.core.root.HuijuiShell
import com.huijui.sunext.edition.core.root.HuiRootStatus
import com.huijui.sunext.edition.core.root.RootStatusRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * 系统守护。
 *
 * 两个开关：
 *  - 防开发者选项被重置：周期性把 development_settings_enabled 写回 1
 *  - Root 掉线守护：Root 没了要告诉用户
 *
 * ⚠️ 其中「Root 掉线守护」的原实现是个**空 if**：
 * ```kotlin
 * if (!isRooted) {
 *     // 触发 Root 丢失提示逻辑
 * }
 * ```
 * 注释写了个待办就没了 —— 开关能打开、能持久化、但什么都不会发生。
 * 现在补成真的发通知，并且恢复时再提示一次。
 */
object SystemGuardian {

    private const val CHANNEL_ID = "huijui_guardian"
    private const val NOTIFICATION_ID = 1003

    private var guardianJob: Job? = null
    private var appContext: Context? = null

    /** Root 掉线的状态保持，避免每次循环都重复通知 */
    private var rootLossNotified = false

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun startGuardian(scope: CoroutineScope) {
        if (guardianJob?.isActive == true) return

        guardianJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                // 两个开关都关着就直接长睡，不做任何 shell 调用
                if (!AppSettings.isAntiDevOptionsEnabled && !AppSettings.isAntiRootLossEnabled) {
                    delay(60_000)
                    continue
                }

                if (AppSettings.isAntiDevOptionsEnabled) {
                    // This option preserves only the developer-options setting it names.
                    HuijuiShell.exec("settings put global development_settings_enabled 1")
                }

                if (AppSettings.isAntiRootLossEnabled) {
                    // Join the same probe as the foreground; pending authorization and
                    // incomplete observations must not become Root-loss notifications.
                    val status = RootStatusRepository.refresh()
                    when (rootAvailabilityNotice(status, rootLossNotified)) {
                        RootAvailabilityNotice.LOST -> {
                            rootLossNotified = true
                            notify("Root 已掉线", "HUI 检测不到 Root 了，模块与守护功能可能已失效")
                        }
                        RootAvailabilityNotice.RESTORED -> {
                            rootLossNotified = false
                            notify("Root 已恢复", "HUI 已重新确认 Root 可用")
                        }
                        null -> Unit
                    }
                }

                // 10 秒一次 shell 太费电；系统设置被重置不是秒级事件，30 秒足够
                delay(30_000)
            }
        }
    }

    fun stopGuardian() {
        guardianJob?.cancel()
        guardianJob = null
    }

    private fun notify(title: String, text: String) {
        val ctx = appContext ?: return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "系统守护", NotificationManager.IMPORTANCE_DEFAULT)
                        .apply { description = "Root 掉线 / 恢复提醒" }
                )
            }
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_hui_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(NOTIFICATION_ID, n)
        }
    }
}

/** Only confirmed availability transitions notify; an unknown result keeps the prior notice. */
internal enum class RootAvailabilityNotice { LOST, RESTORED }

internal fun rootAvailabilityNotice(
    status: HuiRootStatus,
    lossNotified: Boolean
): RootAvailabilityNotice? = when {
    status is HuiRootStatus.NotRooted && !lossNotified -> RootAvailabilityNotice.LOST
    status is HuiRootStatus.Working && lossNotified -> RootAvailabilityNotice.RESTORED
    else -> null
}
