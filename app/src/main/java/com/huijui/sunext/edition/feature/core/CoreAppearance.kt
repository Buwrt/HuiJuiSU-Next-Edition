package com.huijui.sunext.edition.feature.core

/** Separate from the manager theme: a module wallpaper never overwrites the app wallpaper. */
data class CoreAppearance(
    val dim: Float = 0.48f,
    val blurDp: Float = 0f,
    val palette: String = "moonlight",
    val compactCards: Boolean = false,
    val wallpaperName: String? = null
) {
    fun normalized(): CoreAppearance = copy(
        dim = if (dim.isFinite()) dim.coerceIn(0.25f, 0.85f) else 0.48f,
        blurDp = if (blurDp.isFinite()) blurDp.coerceIn(0f, 24f) else 0f,
        palette = palette.takeIf { it in PALETTES } ?: "moonlight",
        wallpaperName = wallpaperName?.takeIf { WALLPAPER_NAME.matches(it) }
    )

    companion object {
        val PALETTES = setOf("moonlight", "glacier", "rose")
        private val WALLPAPER_NAME = Regex("wallpaper_[a-f0-9-]{36}\\.jpg")
        const val MAX_SOURCE_BYTES = 16 * 1024 * 1024
        const val MAX_RENDER_EDGE = 1920
        const val MAX_SOURCE_PIXELS = 100_000_000L
    }
}
