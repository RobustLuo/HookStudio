package dev.hookstudio

import org.junit.Test
import kotlin.test.*

class AppResourcesTest {
    @Test fun `version and icons are bundled and missing files return null`() {
        assertNotNull(AppResources.open("/hookstudio-icon.png")).use { assertTrue(it.readBytes().size > 100) }
        assertEquals(currentVersion(), assertNotNull(AppResources.open("/version.txt")).bufferedReader().use { it.readText().trim() })
        assertNull(AppResources.open("/does-not-exist"))
    }
    @Test fun `resource paths cannot escape archive`() {
        assertFailsWith<IllegalArgumentException> { AppResources.open("/../VERSION") }
    }
}
