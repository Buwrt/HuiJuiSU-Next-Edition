package com.huijui.sunext.edition.feature.settings

import java.io.StringReader
import java.util.Properties
import org.junit.Assert.*
import org.junit.Test

class AppearanceBackupTest {
    private fun text(value: AppearanceBackup = AppearanceBackup()): String = String(AppearanceBackupCodec.encode(value), Charsets.UTF_8)
    private fun decode(value: String): AppearanceBackup = AppearanceBackupCodec.decode(value.toByteArray(Charsets.UTF_8))
    private fun changed(key: String, value: String): String = text().replace(Regex("(?m)^${Regex.escape(key)}=.*$"), "$key=$value")
    private fun rejects(value: String) { assertThrows(IllegalArgumentException::class.java) { decode(value) } }

    @Test fun roundTripPreservesEveryAllowedField() {
        val expected = AppearanceBackup(accent = "CYBER_BLUE", material = "SOFT_GLASS", animation = "SMOOTH",
            animationScale = 1.75f, cornerRadius = 35.5f, wallpaperDim = 0.7f, wallpaperScale = "FIT", language = "ZH_TW",
            coreDim = 0.8f, coreBlur = 12f, corePalette = "rose", coreCompact = true)
        assertEquals(expected, AppearanceBackupCodec.decode(AppearanceBackupCodec.encode(expected)))
    }

    @Test fun outputHasOnlyTheFourteenDeclaredProperties() {
        val properties = Properties().apply { load(StringReader(text())) }
        assertEquals(setOf("format", "schema", "app.accent", "app.material", "app.animation", "app.animationScale",
            "app.cornerRadius", "app.wallpaperDim", "app.wallpaperScale", "app.language",
            "core.dim", "core.blur", "core.palette", "core.compact"), properties.stringPropertyNames())
        assertEquals("1", properties.getProperty("schema"))
    }

    @Test fun unknownMissingAndDuplicateFieldsAreRejected() {
        rejects(text() + "extra.field=value\n")
        rejects(text().replace(Regex("(?m)^app.language=.*\\n"), ""))
        rejects(text() + "app.language=EN\n")
        rejects(text() + "app\\.language=EN\n")
    }

    @Test fun formatAndSchemaMustMatchExactly() {
        rejects(changed("format", "another.format"))
        rejects(changed("schema", "2"))
        rejects(changed("schema", "01"))
    }

    @Test fun enumsBooleansAndLanguageAreStrict() {
        listOf("app.accent", "app.material", "app.animation", "app.wallpaperScale", "app.language", "core.palette").forEach {
            rejects(changed(it, "UNKNOWN"))
        }
        rejects(changed("core.compact", "TRUE"))
        rejects(changed("core.compact", "1"))
    }

    @Test fun numbersMustBeFiniteAndWithinTheExistingUiRanges() {
        val invalid = mapOf("app.animationScale" to "0.49", "app.cornerRadius" to "41",
            "app.wallpaperDim" to "0.91", "core.dim" to "0.24", "core.blur" to "24.1")
        invalid.forEach { (key, value) -> rejects(changed(key, value)) }
        listOf("NaN", "Infinity", "-Infinity", "1e99", "not-a-number").forEach { rejects(changed("core.blur", it)) }
        assertThrows(IllegalArgumentException::class.java) { AppearanceBackupCodec.encode(AppearanceBackup(coreBlur = Float.NaN)) }
    }

    @Test fun emptyOversizedAndInvalidUtf8FilesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { AppearanceBackupCodec.decode(byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { AppearanceBackupCodec.decode(ByteArray(AppearanceBackupCodec.MAX_BYTES + 1)) }
        assertThrows(IllegalArgumentException::class.java) { AppearanceBackupCodec.decode(byteArrayOf(0xC3.toByte(), 0x28)) }
        rejects(text() + "bad=\\uZZZZ\n")
    }

    @Test fun exactlySixtyFourKiBIsAllowed() {
        val base = AppearanceBackupCodec.encode(AppearanceBackup())
        val padding = "\n#".toByteArray(Charsets.UTF_8) + ByteArray(AppearanceBackupCodec.MAX_BYTES - base.size - 2) { 32 }
        assertEquals(AppearanceBackup(), AppearanceBackupCodec.decode(base + padding))
    }

    @Test fun everySupportedLanguageCanRoundTrip() {
        listOf("ZH_CN", "ZH_TW", "EN", "JA", "KO", "RU", "ZAKO").forEach { language ->
            val expected = AppearanceBackup(language = language)
            assertEquals(expected, decode(text(expected)))
        }
    }
}
