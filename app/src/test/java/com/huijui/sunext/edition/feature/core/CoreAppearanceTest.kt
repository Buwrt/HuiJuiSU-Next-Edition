package com.huijui.sunext.edition.feature.core

import org.junit.Assert.*
import org.junit.Test

class CoreAppearanceTest {
    @Test fun savedValuesAreBoundedAndFinite() {
        val invalid = CoreAppearance(dim = Float.NaN, blurDp = Float.POSITIVE_INFINITY, palette = "unknown").normalized()
        assertEquals(0.48f, invalid.dim)
        assertEquals(0f, invalid.blurDp)
        assertEquals("moonlight", invalid.palette)
        val bounded = CoreAppearance(dim = -3f, blurDp = 500f).normalized()
        assertEquals(0.25f, bounded.dim)
        assertEquals(24f, bounded.blurDp)
    }

    @Test fun wallpaperNamesCannotEscapePrivateStorage() {
        listOf("../../wallpaper.jpg", "/sdcard/photo.jpg", "wallpaper_123.jpg", "wallpaper_../foo.jpg").forEach {
            assertNull(CoreAppearance(wallpaperName = it).normalized().wallpaperName)
        }
        val name = "wallpaper_a1234567-1234-1234-1234-123456789abc.jpg"
        assertEquals(name, CoreAppearance(wallpaperName = name).normalized().wallpaperName)
    }

    @Test fun normalizedSettingsPreserveUserChoices() {
        val selected = CoreAppearance(dim = 0.65f, blurDp = 8f, palette = "rose", compactCards = true,
            wallpaperName = "wallpaper_a1234567-1234-1234-1234-123456789abc.jpg")
        assertEquals(selected, selected.normalized())
        assertEquals(CoreAppearance(), CoreAppearance().normalized())
    }
}
