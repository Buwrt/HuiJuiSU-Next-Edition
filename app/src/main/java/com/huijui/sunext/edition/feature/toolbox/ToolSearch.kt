package com.huijui.sunext.edition.feature.toolbox

/** Search the labels users see while retaining the original Chinese names. */
internal fun matchesToolQuery(
    query: String,
    group: String,
    title: String,
    subtitle: String,
    translate: (String) -> String
): Boolean {
    val needle = query.trim()
    return needle.isEmpty() || sequenceOf(group, title, subtitle).any { label ->
        label.contains(needle, ignoreCase = true) || translate(label).contains(needle, ignoreCase = true)
    }
}
