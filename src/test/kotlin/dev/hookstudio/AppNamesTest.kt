package dev.hookstudio

import kotlin.test.*
import org.junit.Test

class AppNamesTest {
    @Test fun `keep default and bilingual names with deterministic locale preference`() {
        val names = parseAppNames("""
            application-label:'企业微信'
            application-label-en-GB:'WeCom UK'
            application-label-zh-TW:'企業微信'
            application-label-en:'WeCom'
            application-label-zh-CN:'企业微信'
        """.trimIndent())
        assertEquals("WeCom", names.english)
        assertEquals("企业微信", names.chinese)
        assertEquals("WeCom / 企业微信", names.displayLabel("com.tencent.wework"))
    }

    @Test fun `keep apostrophes and emoji default labels`() {
        assertEquals("Bob's App", parseAppNames("application-label:'Bob's App'").english)
        assertEquals("🔧", parseAppNames("application-label:'🔧'").displayLabel("com.example.tool"))
    }

    @Test fun `missing or malformed labels fall back to package`() {
        val names = parseAppNames("application: label='not a label record'\napplication-label:''\napplication-label: broken")
        assertEquals("com.example.app", names.bestLabel("com.example.app"))
    }

    @Test fun `handle Windows output and locale only labels`() {
        val names = parseAppNames("application-label-en-US:'Example'\r\napplication-label-zh-Hans:'示例'\r\n")
        assertEquals("Example / 示例", names.displayLabel("com.example.app"))
    }
}
