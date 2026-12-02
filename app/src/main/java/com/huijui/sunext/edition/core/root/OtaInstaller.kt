package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object OtaInstaller {
    suspend fun install(context: Context, stockImage: File, outputImage: File,
        onLog: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        onLog("OTA 安装尚未实现可验证的另一槽位修补和回滚流程，当前不可用。请使用镜像修补与备份功能。")
        false
    }
}
