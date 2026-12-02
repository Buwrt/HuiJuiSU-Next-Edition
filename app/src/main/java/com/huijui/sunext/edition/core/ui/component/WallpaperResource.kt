package com.huijui.sunext.edition.core.ui.component

/** Release a partially configured player even when setup or cancellation throws. */
internal fun <T> createConfiguredWallpaperResource(
    create: () -> T,
    configure: (T) -> Unit,
    release: (T) -> Unit
): T {
    val resource = create()
    try {
        configure(resource)
        return resource
    } catch (failure: Throwable) {
        try {
            release(resource)
        } catch (cleanup: Throwable) {
            if (cleanup !== failure) failure.addSuppressed(cleanup)
        }
        throw failure
    }
}
