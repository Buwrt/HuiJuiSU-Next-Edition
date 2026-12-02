package com.huijui.sunext.edition.core.root

/** Only one complete id record can establish the credentials used by a probe. */
internal object RootIdentity {
    private val identity = Regex("""uid=([0-9]+)(?:\([^\r\n)]*\))?\s+gid=[0-9]+(?:\([^\r\n)]*\))?(?:\s+[^\r\n]*)?""")

    fun uid(output: String): Int? {
        // Ignore prose banners, but reject duplicate/conflicting identity records.
        val record = output.lineSequence().map { it.trim() }
            .filter { it.startsWith("uid=") }.singleOrNull() ?: return null
        return identity.matchEntire(record)?.groupValues?.get(1)?.toIntOrNull()
    }
}
