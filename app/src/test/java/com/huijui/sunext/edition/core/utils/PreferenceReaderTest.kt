package com.huijui.sunext.edition.core.utils

import org.junit.Assert.*
import org.junit.Test

class PreferenceReaderTest {
    @Test fun wrongTypesFallBackWithoutCrashingStartup() {
        val read = PreferenceReader(mapOf("name" to 8, "enabled" to "true", "time" to 2, "count" to 3L, "set" to setOf("ok", 4)))
        assertEquals("default", read.getString("name", "default"))
        assertFalse(read.getBoolean("enabled", false))
        assertEquals(9L, read.getLong("time", 9L))
        assertEquals(7, read.getInt("count", 7))
        assertEquals(emptySet<String>(), read.getStringSet("set", emptySet()))
    }
    @Test fun nonFiniteAndOutOfRangeValuesCannotReachSliders() {
        val read = PreferenceReader(mapOf("nan" to Float.NaN, "infinity" to Float.POSITIVE_INFINITY, "low" to -10f, "high" to 80f, "integer" to 8))
        assertEquals(0.2f, read.boundedFloat("nan", 0.2f, 0f, 0.9f))
        assertEquals(1f, read.boundedFloat("infinity", 1f, 0.5f, 2f))
        assertEquals(0f, read.boundedFloat("low", 24f, 0f, 40f))
        assertEquals(40f, read.boundedFloat("high", 24f, 0f, 40f))
        assertEquals(24f, read.boundedFloat("integer", 24f, 0f, 40f))
    }
    @Test fun validValuesAndMissingDefaultsArePreserved() {
        val read = PreferenceReader(mapOf("name" to "English", "enabled" to true, "time" to 20L, "count" to 6, "set" to setOf("one"), "dim" to 0.4f))
        assertEquals("English", read.getString("name", null))
        assertTrue(read.getBoolean("enabled", false))
        assertEquals(20L, read.getLong("time", 0))
        assertEquals(6, read.getInt("count", 0))
        assertEquals(setOf("one"), read.getStringSet("set", emptySet()))
        assertEquals(0.4f, read.boundedFloat("dim", 0.2f, 0f, 0.9f))
        assertNull(read.getString("missing", null))
    }
}
