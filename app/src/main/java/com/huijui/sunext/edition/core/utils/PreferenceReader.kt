package com.huijui.sunext.edition.core.utils

/** Tolerate corrupt preference types without preventing application startup. */
internal class PreferenceReader(private val values: Map<String, *>) {
    fun getString(key: String, fallback: String?): String? = values[key] as? String ?: fallback
    fun getBoolean(key: String, fallback: Boolean): Boolean = values[key] as? Boolean ?: fallback
    fun getLong(key: String, fallback: Long): Long = values[key] as? Long ?: fallback
    fun getInt(key: String, fallback: Int): Int = values[key] as? Int ?: fallback
    fun getStringSet(key: String, fallback: Set<String>): Set<String> =
        (values[key] as? Set<*>)?.takeIf { set -> set.all { it is String } }
            ?.map { it as String }?.toSet() ?: fallback
    fun boundedFloat(key: String, fallback: Float, min: Float, max: Float): Float =
        (values[key] as? Float)?.takeIf { it.isFinite() }?.coerceIn(min, max) ?: fallback
}
