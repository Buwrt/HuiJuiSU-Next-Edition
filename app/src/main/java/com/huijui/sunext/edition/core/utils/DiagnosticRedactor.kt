package com.huijui.sunext.edition.core.utils

/** Best-effort removal of common secrets before local logs are stored or shared. */
internal object DiagnosticRedactor {
    private const val HIDDEN = "[已遮盖]"
    private val privateKey = Regex(
        "-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----.*?(?:-----END (?:[A-Z0-9]+ )*PRIVATE KEY-----|$)",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val secretHeaders = Regex(
        "^(\\s*(?:Authorization|Proxy-Authorization|Cookie|Set-Cookie)\\s*:\\s*).*$",
        setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
    )
    private val bearer = Regex("\\bBearer\\s+[A-Za-z0-9._~+/=-]+", RegexOption.IGNORE_CASE)
    private val credentialNames = "password|passwd|pwd|token|access_token|refresh_token|api[_-]?key|client_secret|secret|private_key|keybox|authorization|cookie|android_id|serial(?:_number)?|imei|imsi|device_id|密码"
    private val secretValues = Regex(
        "((?:\\\"|')?(?:$credentialNames)(?:\\\"|')?\\s*[=:]\\s*)(?:\\\"(?:\\\\.|[^\\\"\\\\])*\\\"|'[^']*'|[^\\s,;&}]+)",
        RegexOption.IGNORE_CASE
    )
    private val urlCredentials = Regex("(https?://)[^/@\\s]+:[^/@\\s]+@", RegexOption.IGNORE_CASE)
    private val privateUri = Regex("\\b(?:content|file)://[^\\s\\\"'<>]+", RegexOption.IGNORE_CASE)
    private val sharedStoragePath = Regex("(?:/storage/(?:emulated/\\d+|self/primary|[A-Za-z0-9-]+)|/sdcard)(?:/[^\\s\\\"'<>]*)?")
    private val linuxHome = Regex("(/home/)[^/\\s]+")
    private val windowsHome = Regex("([A-Za-z]:\\\\Users\\\\)[^\\\\\\s]+", RegexOption.IGNORE_CASE)
    private val email = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
    // Covers a PEM body when a legacy log was already truncated before its BEGIN marker.
    private val opaqueLine = Regex("^[A-Za-z0-9+/]{48,}={0,2}\\r?$", RegexOption.MULTILINE)

    fun redact(text: String): String {
        var safe = privateKey.replace(text, HIDDEN)
        safe = secretHeaders.replace(safe) { it.groupValues[1] + HIDDEN }
        safe = bearer.replace(safe, "Bearer $HIDDEN")
        safe = secretValues.replace(safe) { it.groupValues[1] + HIDDEN }
        safe = urlCredentials.replace(safe) { it.groupValues[1] + HIDDEN + "@" }
        safe = privateUri.replace(safe, "[文件 URI 已遮盖]")
        safe = sharedStoragePath.replace(safe, "[用户文件路径已遮盖]")
        safe = linuxHome.replace(safe) { it.groupValues[1] + HIDDEN }
        safe = windowsHome.replace(safe) { it.groupValues[1] + HIDDEN }
        safe = email.replace(safe, "[邮箱已遮盖]")
        return opaqueLine.replace(safe, HIDDEN)
    }
}
