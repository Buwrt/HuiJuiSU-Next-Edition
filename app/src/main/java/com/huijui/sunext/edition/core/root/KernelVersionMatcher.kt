package com.huijui.sunext.edition.core.root

/** Match the running kernel's KMI, never the installed Android userspace version. */
object KernelVersionMatcher {
    data class GkiInfo(val branch: String, val arch: String)

    private val branches = listOf(
        "android12-5.10", "android13-5.10", "android13-5.15", "android14-5.15",
        "android14-6.1", "android15-6.6", "android16-6.12", "android17-6.18"
    )

    fun supportedBranches(): List<String> = branches

    fun currentArchitecture(): String = when (System.getProperty("os.arch")?.lowercase()) {
        "aarch64", "arm64", "arm64-v8a" -> "arm64"
        else -> System.getProperty("os.arch").orEmpty()
    }

    fun getCurrentGkiInfo(): GkiInfo? = matchKmi(currentKernelRelease(), currentArchitecture())

    fun currentKernelRelease(): String = System.getProperty("os.version")?.trim().orEmpty()

    fun kernelFamily(release: String): String? =
        Regex("""^(\d+\.\d+)\.\d+(?:[-+.].*)?$""").find(release.trim())?.groupValues?.get(1)

    fun matchKmi(kernelRelease: String, arch: String): GkiInfo? {
        if (arch.lowercase() !in setOf("arm64", "aarch64", "arm64-v8a")) return null
        val family = kernelFamily(kernelRelease) ?: return null
        val android = Regex("""(?:^|-)android(\d+)(?:-|$)""")
            .find(kernelRelease.trim())?.groupValues?.get(1) ?: return null
        val branch = "android$android-$family"
        return branch.takeIf { it in branches }?.let { GkiInfo(it, "arm64") }
    }

    fun assetName(branch: String): String = "hui_${branch.replace('-', '_')}.ko"

    fun getExpectedKoFileName(): String? = getCurrentGkiInfo()?.let { assetName(it.branch) }

    fun describe(): String {
        val release = currentKernelRelease()
        val info = getCurrentGkiInfo()
        return if (info != null) "内核 $release → ${info.branch}" else
            "内核 $release → KMI 无法确认，不按 Android 系统版本猜测模块"
    }
}
