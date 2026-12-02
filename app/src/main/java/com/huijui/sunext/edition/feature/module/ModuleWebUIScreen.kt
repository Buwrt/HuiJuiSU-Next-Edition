package com.huijui.sunext.edition.feature.module

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.huijui.sunext.edition.core.root.ModuleManager
import com.huijui.sunext.edition.core.ui.design.HuiTopBar
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream
import java.io.File

/** Static module UI; only a validated, app-owned copy of webroot is exposed. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ModuleWebUIScreen(moduleName: String, htmlPath: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var stagedPath by remember(htmlPath) { mutableStateOf<String?>(null) }
    var loading by remember(htmlPath) { mutableStateOf(true) }
    var error by remember(htmlPath) { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(htmlPath, reloadKey) {
        loading = true
        error = null
        stagedPath = null
        try {
            stagedPath = ModuleManager.prepareWebUi(context, htmlPath)
            if (stagedPath == null) error = "无法读取模块 WebUI。请检查 Root 权限与模块 webroot/index.html。"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = "WebUI 读取失败：" + (failure.message ?: "未知错误")
        } finally {
            loading = false
        }
    }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onBack()
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF121212))) {
        HuiTopBar(
            title = moduleName, subtitle = "MODULE WEBUI", onBack = onBack,
            modifier = Modifier.padding(horizontal = 8.dp),
            trailing = {
                IconButton(onClick = { if (stagedPath == null) reloadKey++ else { error = null; webView?.reload() } }) {
                    Icon(Icons.Default.Refresh, "刷新 WebUI", tint = Color.White)
                }
            }
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { message ->
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message, color = Color(0xFFEF9A9A))
                TextButton(onClick = { reloadKey++ }) { Text("重试") }
            }
        }
        val path = stagedPath
        if (path != null) key(path, reloadKey) {
            val root = remember(path) { File(path).canonicalFile.parentFile!! }
            fun allowed(uri: Uri): Boolean = runCatching {
                uri.scheme == "file" && File(uri.path.orEmpty()).canonicalFile.toPath().startsWith(root.toPath())
            }.getOrDefault(false)
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        settings.allowContentAccess = false
                        settings.allowFileAccessFromFileURLs = false
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setSupportMultipleWindows(false)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !allowed(request.url)
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                if (allowed(request.url)) return null
                                return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            override fun onPageFinished(view: WebView, url: String) { loading = false }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                                if (request.isForMainFrame) {
                                    error = "页面加载失败：" + failure.description
                                    loading = false
                                }
                            }
                        }
                        loadUrl(Uri.fromFile(File(path)).toString())
                        webView = this
                    }
                },
                onRelease = { view ->
                    if (webView === view) webView = null
                    view.stopLoading()
                    view.webChromeClient = null
                    view.destroy()
                }
            )
        }
    }
}
