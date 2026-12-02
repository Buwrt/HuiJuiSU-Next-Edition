package com.huijui.sunext.edition.core.root

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.huijui.sunext.edition.core.utils.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一条「可被授权的应用」记录。
 *
 * granted 由本次后端回读的 RootPolicyState.Confirmed 投影。
 * 持久化的显示缓存不代表应用仍有 Root 授权。
 */
data class RootAppEntry(
    val packageName: String,
    val label: String,
    val isSystem: Boolean
) {
    fun toRootApp(granted: Boolean) = RootApp(packageName, label, isSystem, granted)
}

data class RootApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val granted: Boolean
)

/**
 * 超级用户（Root 授权）数据源。
 *
 * 重构前这里是个空壳：
 *   - `SuperUserScreen` 里 `mockApps = listOf("com.termux", "com.android.shell", "com.example.hacker")`
 *     —— 三个写死的字符串，跟设备上装了什么毫无关系；
 *   - `SuperUserManager.init(context)` 全项目**从未被调用**，`appContext` 恒为 null，
 *     于是 `getAllowlist()` 永远返回空集、`saveAllowlist()` 是个空操作。
 *     表现：拨开关当场有效，退出再进全部归零，而且主页的「授权 N」永远是 0。
 *
 * 现在：应用列表走 PackageManager 真实枚举，授权集合使用已核验的 policyState，
 * 图标按需解码 + LruCache，不在主线程碰磁盘。
 */
object SuperUserRepository {

    private const val ICON_CACHE_ENTRIES = 160

    private val grantMutex = Mutex()
    private val policyStore = VerifiedPolicyStore { state ->
        AppSettings.grantedApps = state.confirmedPackages
    }
    val policyState: StateFlow<RootPolicyState> = policyStore.state
    @Volatile private var operationError = ""
    val lastError: String get() = operationError.ifBlank { HuijuiDeviceBridge.lastError }

    internal fun onRootObservation(status: HuiRootStatus, health: RootProbeHealth) {
        policyStore.updateRoot(status, health)
    }

    private fun beginPolicyRead(requireConfirmed: Boolean = false): PolicyReadLease? =
        policyStore.beginRead(requireConfirmed)

    private fun publishPolicyState(lease: PolicyReadLease, state: RootPolicyState): RootPolicyState =
        policyStore.complete(lease, state)

    private val iconCache = LruCache<String, ImageBitmap>(ICON_CACHE_ENTRIES)

    /** 枚举本机所有可授权应用（不含自己）。耗时操作，必须挂在 IO 上。 */
    suspend fun loadInstalledApps(context: Context): List<RootAppEntry> = withContext(Dispatchers.IO) {
        refreshPolicies(context)
        val pm = context.packageManager
        val self = context.packageName

        val entries = ArrayList<RootAppEntry>(256)

        // 多级回退：某些 ROM 上带 GET_META_DATA 的查询会抛异常或返回极少条目，
        // 之前只调一次、失败就 getOrDefault(emptyList())，于是「超级用户页开了但
        // 一个应用都看不到」。这里逐级降级，最后用 LAUNCHER 意图兜底。
        val installed = runCatching { pm.getInstalledApplications(PackageManager.GET_META_DATA) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: runCatching { pm.getInstalledApplications(0) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching {
                pm.queryIntentActivities(
                    android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER),
                    0
                ).mapNotNull { it.activityInfo?.applicationInfo }
            }.getOrDefault(emptyList())

        for (info in installed) {
            val pkg = info.packageName ?: continue
            if (pkg == self) continue
            val label = runCatching { pm.getApplicationLabel(info).toString() }
                .getOrDefault(pkg)
            val isSystem = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
            entries.add(RootAppEntry(pkg, label, isSystem))
        }

        // ⚠️ 排序**不能**带「已授权优先」：那样用户一拨开关，这一行就会跳到列表顶部，
        //    手指还在屏幕上，视觉上非常突兀。授权与否用「已授权」筛选tab去查。
        entries.sortWith(
            compareBy<RootAppEntry> { it.isSystem }
                .thenBy { it.label.lowercase() }
        )
        entries
    }

    /** Serialize toggles and expose only a complete, backend-confirmed snapshot. */
    suspend fun setGranted(context: Context, packageName: String, granted: Boolean): Boolean = grantMutex.withLock {
        operationError = ""
        RootStatusRepository.refresh(force = true)
        val lease = beginPolicyRead(requireConfirmed = true)
        if (lease == null) {
            operationError = "授权列表尚未核验，请刷新或在原管理器中修改。"
            return@withLock false
        }
        try {
            val ok = if (granted) HuijuiDeviceBridge.grantRootToApp(context, packageName)
                else HuijuiDeviceBridge.revokeRootFromApp(context, packageName)
            if (!ok) {
                operationError = HuijuiDeviceBridge.lastError.ifBlank { "底层拒绝修改授权，请在原管理器中确认。" }
                publishPolicyState(lease, RootPolicyState.Failed(operationError))
                return@withLock false
            }
            // Read all packages again: one UID may belong to several installed packages.
            val state = syncGrantedApps(context, lease)
            if (state !is RootPolicyState.Confirmed) {
                operationError = "修改请求已执行，但授权列表未能重新核验；请在原管理器确认结果。"
                return@withLock false
            }
            // A backend may change again between its per-UID verification and the full
            // readback. Keep the authoritative snapshot, but do not claim the request won.
            if (!state.confirmsGrant(packageName, granted)) {
                operationError = "后端回读的授权状态与本次请求不一致，已显示实际结果，请核对后重试。"
                return@withLock false
            }
            true
        } catch (cancelled: CancellationException) {
            publishPolicyState(lease, RootPolicyState.Failed("授权核验已取消，请刷新后确认结果。"))
            throw cancelled
        } catch (_: Exception) {
            operationError = "授权操作未能完整核验，请刷新或在原管理器中确认。"
            publishPolicyState(lease, RootPolicyState.Failed(operationError))
            false
        }
    }

    suspend fun refreshPolicies(context: Context): RootPolicyState = grantMutex.withLock {
        RootStatusRepository.refresh()
        val lease = beginPolicyRead() ?: return@withLock policyState.value
        try {
            syncGrantedApps(context, lease)
        } catch (cancelled: CancellationException) {
            publishPolicyState(lease, RootPolicyState.Failed("授权核验已取消，请重试。"))
            throw cancelled
        } catch (_: Exception) {
            publishPolicyState(lease, RootPolicyState.Failed("授权列表核验失败，请重新刷新。"))
        }
    }

    private suspend fun syncGrantedApps(context: Context, lease: PolicyReadLease): RootPolicyState {
        val state = HuijuiDeviceBridge.readPolicyState(context)
        return publishPolicyState(lease, state)
    }

    fun grantedCount(): Int? = (policyState.value as? RootPolicyState.Confirmed)?.packages?.size

    /**
     * 应用图标。
     *
     * 之前没有图标（纯文字列表），而「读真实应用图标」这句写在引导页文案里 ——
     * 文案和实现对不上。这里按 packageName + 像素尺寸做 key 缓存，
     * 列表滚动时不会反复 decode；换主题/换分辨率自然失效重建。
     */
    suspend fun loadIcon(context: Context, packageName: String, sizePx: Int): ImageBitmap? =
        withContext(Dispatchers.Default) {
            val px = sizePx.coerceIn(16, 256)
            val key = "$packageName@$px"
            iconCache.get(key)?.let { return@withContext it }

            runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, bitmap.width, bitmap.height)
                drawable.draw(canvas)
                bitmap.asImageBitmap().also { iconCache.put(key, it) }
            }.getOrNull()
        }

    fun clearIconCache() {
        iconCache.evictAll()
    }
}
