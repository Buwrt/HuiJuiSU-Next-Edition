package com.huijui.sunext.edition.core.utils

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperSelectionTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun clearingSelectionDoesNotUnlinkPersistedPathsOrLastDurableWallpaper() {
        val privateDocument = temporary.newFile("user-settings.json").apply { writeText("important") }
        val lastWallpaper = temporary.newFile("custom_bg.mp4").apply { writeText("last persisted wallpaper") }
        val previousImage = AppSettings.customImagePath
        val previousVideo = AppSettings.customVideoPath
        val previousType = AppSettings.wallpaperType
        try {
            // Legacy/corrupt preference data must not turn the reset button into arbitrary deletion.
            AppSettings.customImagePath = privateDocument.absolutePath
            AppSettings.customVideoPath = lastWallpaper.absolutePath
            AppSettings.wallpaperType = WallpaperType.IMAGE
            AppSettings.clearCustomWallpaper()
            assertNull(AppSettings.customImagePath)
            assertNull(AppSettings.customVideoPath)
            assertEquals(WallpaperType.VIDEO, AppSettings.wallpaperType)
            assertEquals("important", privateDocument.readText())
            // Saving preferences is asynchronous: a process restart may still select this file.
            assertEquals("last persisted wallpaper", lastWallpaper.readText())
        } finally {
            AppSettings.customImagePath = previousImage
            AppSettings.customVideoPath = previousVideo
            AppSettings.wallpaperType = previousType
        }
    }
}
