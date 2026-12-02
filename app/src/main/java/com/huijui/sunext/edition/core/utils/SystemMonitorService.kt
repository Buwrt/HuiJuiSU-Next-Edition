package com.huijui.sunext.edition.core.utils

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.huijui.sunext.edition.MainActivity
import com.huijui.sunext.edition.R
import com.huijui.sunext.edition.core.root.CheatSentinel
import com.huijui.sunext.edition.core.root.CpuInfoProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SystemMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var monitorJob: Job? = null
    private val riskNotices = SentinelNoticePolicy()

    @Volatile private var foregroundStarted = false

    // 🚀 核心功耗优化：感知屏幕状态
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (foregroundStarted && intent?.action in setOf(
                    Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_BATTERY_LOW, Intent.ACTION_BATTERY_OKAY
                )) {
                reconcileMonitoring()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // 动态注册屏幕广播
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppSettings.systemMonitorEnabled = false
            AppSettings.save()
        }
        // A sticky restart must not resurrect a monitor the user has disabled.
        if (!AppSettings.systemMonitorEnabled) {
            stopMonitoring()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!foregroundStarted) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification(0f, 0L, false, "初始化中…"))
                foregroundStarted = true
            } catch (rejected: RuntimeException) {
                // Android may reject promotion after its foreground-service quota is exhausted.
                android.util.Log.w("SystemMonitorService", "Foreground service promotion rejected", rejected)
                stopAfterSystemLimit()
                return START_NOT_STICKY
            }
        }
        reconcileMonitoring()
        return START_STICKY
    }

    private fun reconcileMonitoring() {
        when (val state = samplingState()) {
            SystemMonitorState.ACTIVE -> startMonitoring()
            else -> {
                stopMonitoring()
                showPausedState(state)
            }
        }
    }

    private fun samplingState(): SystemMonitorState = systemMonitorState(
        enabled = AppSettings.systemMonitorEnabled,
        interactive = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive,
        batteryPercent = getBatteryLevel()
    )

    private fun showPausedState(state: SystemMonitorState) {
        if (state == SystemMonitorState.DISABLED) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        val reason = if (state == SystemMonitorState.LOW_BATTERY) "电量过低，监控已暂停" else "灭屏，监控已暂停"
        updateNotification(buildNotification(0f, 0L, false, reason))
    }

    // API 35+ dataSync services must stop within seconds of this callback.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopAfterSystemLimit()
    }

    private fun stopAfterSystemLimit() {
        stopMonitoring()
        try {
            AppSettings.systemMonitorEnabled = false
            AppSettings.save()
        } finally {
            try { stopForegroundCompat() } finally { stopSelf() }
        }
    }

    private fun startMonitoring() {
        if (monitorJob?.isActive == true) return

        monitorJob = serviceScope.launch {
            // 作弊哨兵节拍：每 10 次采样（约 80 秒）检查一次，避免频繁拉 ps
            var sentinelTick = 0

            while (isActive) {
                // Check current conditions too: a sticky restart may occur without a screen broadcast.
                val state = samplingState()
                if (state != SystemMonitorState.ACTIVE) {
                    showPausedState(state)
                    break
                }
                try {
                    val status = CpuInfoProvider.getStatus()
                    val avgFreqMhz = if (status.cores.isNotEmpty()) {
                        status.cores.map { it.curFreq }.average().toLong() / 1000
                    } else 0L

                    val notification = buildNotification(
                        temperature = status.temperature,
                        avgFreqMhz = avgFreqMhz,
                        performanceMode = status.performanceMode,
                        governor = status.currentGovernor
                    )
                    currentCoroutineContext().ensureActive()
                    updateNotification(notification)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                // Risk observations only notify; CPU monitoring never changes backend grants or locks.
                if (AppSettings.cheatSentinelEnabled) {
                    sentinelTick++
                    if (sentinelTick >= 10) {
                        sentinelTick = 0
                        try {
                            val report = CheatSentinel.inspect(this@SystemMonitorService)
                            if (riskNotices.shouldNotify(report)) {
                                notifyRisk(report)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // 哨兵自身绝不能把监控服务带崩
                        }
                    }
                }

                // 🚀 稍微拉长一下间隔，5秒会做很多无用功，8秒足够
                delay(UPDATE_INTERVAL_MS) 
            }
        }
    }

    private fun notifyRisk(report: CheatSentinel.Report) {
        val target = report.target?.take(80) ?: "相关应用"
        val message = "检测到 $target 的风险进程组合，请在实际 Root 后端核对授权。" +
            "监控未自动清理环境、撤销授权或锁定。"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hui_foreground)
            .setContentTitle("Root 风险提示")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        if (foregroundStarted) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(RISK_NOTIFICATION_ID, notification)
        }
    }

    private fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        foregroundStarted = false
        // minSdk 26，SDK_INT >= N 恒成立；旧的三参/布尔重载已在 API 33 废弃
        stopForeground(STOP_FOREGROUND_REMOVE)
        // 🚀 闭环清理：强行撤掉通知，不留幽灵
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
    }

    override fun onDestroy() {
        stopMonitoring()
        serviceScope.cancel()
        stopForegroundCompat()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun getBatteryLevel(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    private fun buildNotification(
        temperature: Float,
        avgFreqMhz: Long,
        performanceMode: Boolean,
        governor: String
    ): Notification {
        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, SystemMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val statusText = buildString {
            if (temperature > 0) append("🌡️ ${"%.1f".format(temperature)}°C") else append("🌡️ —")
            if (avgFreqMhz > 0) {
                if (isNotEmpty()) append(" · ")
                append("⚡ ${"%.2f".format(avgFreqMhz / 1000.0f)}GHz")
            }
            if (performanceMode) {
                if (isNotEmpty()) append(" · ")
                append("🚀 性能模式")
            } else if (governor.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(governor)
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hui_foreground)
            .setContentTitle("HuiJuiSU 监控")
            .setContentText(statusText)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "停止监控", stopIntent)
            .build()
    }

    private fun updateNotification(notification: Notification) {
        if (!foregroundStarted) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        // minSdk 26 == O，渠道 API 一定可用
        val channel = NotificationChannel(
            CHANNEL_ID, "系统监控", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "显示 CPU/内存/温度实时状态"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "huijui_system_monitor"
        private const val NOTIFICATION_ID = 1001
        private const val RISK_NOTIFICATION_ID = 1004
        // 🚀 从 5秒 改为 8秒，降低唤醒频率
        private const val UPDATE_INTERVAL_MS = 8_000L 
        const val ACTION_STOP = "com.huijui.sunext.edition.STOP_MONITOR"

        fun start(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, SystemMonitorService::class.java))
            true
        } catch (rejected: RuntimeException) {
            // User-visible callers can report refusal without crashing or leaving the switch enabled.
            AppSettings.systemMonitorEnabled = false
            AppSettings.save()
            android.util.Log.w("SystemMonitorService", "Foreground service start rejected", rejected)
            false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SystemMonitorService::class.java))
        }
    }
}
