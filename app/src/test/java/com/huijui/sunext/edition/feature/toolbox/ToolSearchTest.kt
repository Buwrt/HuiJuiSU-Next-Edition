package com.huijui.sunext.edition.feature.toolbox

import com.huijui.sunext.edition.core.ui.language.HuiStrings
import com.huijui.sunext.edition.core.ui.language.LanguageMode
import org.junit.Assert.*
import org.junit.Test

class ToolSearchTest {
    private fun matches(query: String, title: String, mode: LanguageMode = LanguageMode.EN): Boolean =
        matchesToolQuery(query, "设备与测试", title, "读取设备信息") { HuiStrings.tr(it, mode) }

    @Test fun displayedEnglishNamesAreSearchable() {
        assertTrue(matches("sensors", "传感器"))
        assertTrue(matches("backup", "分区备份"))
        assertTrue(matches("screen test", "屏幕测试"))
    }

    @Test fun originalChineseNamesRemainSearchable() {
        assertTrue(matches("传感器", "传感器"))
        assertTrue(matches("备份", "分区备份"))
    }

    @Test fun localizedGroupAndSubtitleAreSearchable() {
        assertTrue(matches("Device & tests", "传感器"))
        assertTrue(matchesToolQuery("Reading device", "设备与测试", "传感器", "读取设备信息") {
            if (it == "读取设备信息") "Reading device information" else it
        })
    }

    @Test fun traditionalChineseNamesAreSearchable() {
        assertTrue(matches("感測器", "传感器", LanguageMode.ZH_TW))
        assertTrue(matches("螢幕", "屏幕测试", LanguageMode.ZH_TW))
    }

    @Test fun whitespaceAndCaseAreIgnoredAndMissesRemainEmpty() {
        assertTrue(matches("  SeNSOrS  ", "传感器"))
        assertTrue(matches("  ", "传感器"))
        assertFalse(matches("not-a-tool", "传感器"))
    }
}
