package com.huijui.sunext.edition.core.root

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 超级用户白名单：`/data/adb/huijui/.allowlist`
 *
 * 格式与 KernelSU 同构：`uid:package:flags`（flags bit0 = 允许 su）。
 * 这份文件是**唯一真相**；Compose 里的 grantedApps 只是它的投影。
 * 模块/守护进程只读这个文件，因此 App 侧「拨开关」必须真正写盘而不是只改内存。
 */
object AllowlistFile {

    const val DIR = "/data/adb/huijui"
    const val PATH = "$DIR/.allowlist"

    data class Entry(val uid: Int, val pkg: String, val flags: Int = 1) {
        fun allows(): Boolean = flags and 1 == 1
    }

    suspend fun write(context: Context, packages: Set<String>): Boolean =
        withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val entries = packages.mapNotNull { pkg ->
                runCatching { Entry(pm.getPackageUid(pkg, 0), pkg) }.getOrNull()
            }.sortedBy { it.uid }

            val body = buildString {
                appendLine("# huijui allowlist: uid:package:flags")
                entries.forEach { appendLine("${it.uid}:${it.pkg}:${it.flags}") }
                if (entries.isEmpty()) appendLine("# (empty)")
            }
            val b64 = Base64.encodeToString(body.toByteArray(), Base64.NO_WRAP)

            val r = RootExec.run(
                "mkdir -p $DIR && chmod 700 $DIR && " +
                    "echo '$b64' | base64 -d > $PATH.tmp && " +
                    "mv -f $PATH.tmp $PATH && chmod 600 $PATH && " +
                    "grep -c ':' $PATH"
            )
            r.ok
        }

    suspend fun read(): List<Entry> = withContext(Dispatchers.IO) {
        val r = RootExec.run("cat $PATH 2>/dev/null")
        if (!r.ok) return@withContext emptyList()
        r.out.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val p = line.split(':')
                val uid = p.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                val pkg = p.getOrNull(1) ?: return@mapNotNull null
                Entry(uid, pkg, p.getOrNull(2)?.toIntOrNull() ?: 1)
            }
            .toList()
    }

    suspend fun isAllowed(uid: Int): Boolean = read().any { it.uid == uid && it.allows() }
}
