package com.huijui.sunext.edition.core.root

/** Pure policy shared by resource validation and every public module mutation path. */
object BuiltinCoreContract {
    const val ID = "hui_core"
    const val VERSION = "v2.0Plus"
    const val PROTOCOL = 1
    const val MIN_SNAPSHOT_INTERVAL_MS = 10_000L
    const val SNAPSHOT_TIMEOUT_MS = 5_000L
    private val protectedIds = setOf(ID, "hui_core_v2plus")
    private val moduleId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")

    fun isProtectedId(id: String): Boolean = id in protectedIds
    fun isManageableModuleId(id: String): Boolean = moduleId.matches(id) && !isProtectedId(id)

    /** Assets are fixed root-level resources, never scripts or caller-selected paths. */
    fun validResourcePath(path: String): Boolean = path in setOf("policy.json", "NOTICE.txt")

    fun validManifest(id: String, version: String, protocol: Int, builtin: Boolean): Boolean =
        id == ID && version == VERSION && protocol == PROTOCOL && builtin

    data class RuntimeInventory(
        val rootConfirmed: Boolean,
        val zygiskInstalled: Boolean,
        val lsposedInstalled: Boolean,
        val hmaInstalled: Boolean,
        val wirelessAdbEnabled: Boolean?
    )

    /** Only exact markers from our fixed probe are accepted; arbitrary log substrings are not status. */
    fun parseRuntime(text: String): RuntimeInventory {
        val fields = text.lineSequence().mapNotNull {
            val at = it.indexOf('=')
            if (at <= 0) null else it.substring(0, at) to it.substring(at + 1).trim()
        }.toMap()
        return RuntimeInventory(
            rootConfirmed = fields["HUI_CORE_UID"] == "0",
            zygiskInstalled = fields["HUI_CORE_ZYG"] == "1",
            lsposedInstalled = fields["HUI_CORE_LSP"] == "1",
            hmaInstalled = fields["HUI_CORE_HMA"] == "1",
            wirelessAdbEnabled = when (fields["HUI_CORE_WIFI_ADB"]) {
                "0" -> false
                "1" -> true
                else -> null
            }
        )
    }
}
