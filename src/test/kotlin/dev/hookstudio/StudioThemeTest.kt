package dev.hookstudio

import java.awt.Color
import java.util.ArrayDeque
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.test.*
import org.junit.Test

class StudioThemeTest {
    private class FakeRunner(vararg results: CommandResult) : CommandRunner {
        private val results = ArrayDeque(results.toList())
        val requests = mutableListOf<CommandRequest>()
        override fun execute(request: CommandRequest): CommandResult {
            requests += request
            return results.removeFirst()
        }
    }

    @Test fun `unknown or missing preference follows system`() {
        assertEquals(StudioThemeMode.SYSTEM, StudioThemeMode.parse(null))
        assertEquals(StudioThemeMode.SYSTEM, StudioThemeMode.parse("invalid"))
        StudioThemeMode.entries.forEach { assertEquals(it, StudioThemeMode.parse(it.name)) }
    }

    @Test fun `theme preference survives a new settings instance`() {
        val node = Preferences.userRoot().node("dev/hookstudio/test-appearance-${UUID.randomUUID()}")
        try {
            assertEquals(StudioThemeMode.SYSTEM, StudioThemeSettings(node).readMode())
            StudioThemeMode.entries.forEach { mode ->
                assertTrue(StudioThemeSettings(node).saveMode(mode))
                assertEquals(mode, StudioThemeSettings(node).readMode())
            }
            node.put("mode", "broken-value")
            assertEquals(StudioThemeMode.SYSTEM, StudioThemeSettings(node).readMode())
        } finally { node.removeNode(); node.flush() }
    }

    @Test fun `unavailable settings do not prevent switching or launch`() {
        val node = Preferences.userRoot().node("dev/hookstudio/test-appearance-${UUID.randomUUID()}")
        val settings = StudioThemeSettings(node)
        node.removeNode()
        assertEquals(StudioThemeMode.SYSTEM, settings.readMode())
        assertFalse(settings.saveMode(StudioThemeMode.DARK))
    }

    @Test fun `explicit mode overrides system and system mode resolves both appearances`() {
        for (systemDark in listOf(false, true)) {
            assertFalse(StudioTheme.effectiveDark(StudioThemeMode.LIGHT, systemDark))
            assertTrue(StudioTheme.effectiveDark(StudioThemeMode.DARK, systemDark))
            assertEquals(systemDark, StudioTheme.effectiveDark(StudioThemeMode.SYSTEM, systemDark))
        }
    }

    @Test fun `macOS dark appearance and missing style for light are recognized`() {
        val dark = FakeRunner(CommandResult(0, "Dark\n"))
        assertEquals(true, SystemThemeDetector(dark, "Mac OS X", emptyMap()).detectDark())
        assertEquals(listOf("/usr/bin/defaults", "read", "-g", "AppleInterfaceStyle"), dark.requests.single().args)
        val light = FakeRunner(CommandResult(1, "The domain/default pair of (kCFPreferencesAnyApplication, AppleInterfaceStyle) does not exist"))
        assertEquals(false, SystemThemeDetector(light, "Mac OS X", emptyMap()).detectDark())
        assertEquals(false, SystemThemeDetector(FakeRunner(CommandResult(0, "Light")), "Mac OS X").detectDark())
    }

    @Test fun `failed system detection leaves appearance unknown`() {
        assertNull(SystemThemeDetector(FakeRunner(CommandResult(124, "timeout")), "Mac OS X").detectDark())
        assertNull(SystemThemeDetector(FakeRunner(CommandResult(1, "permission denied")), "Mac OS X").detectDark())
        val throwing = CommandRunner { throw IllegalStateException("unavailable") }
        assertNull(SystemThemeDetector(throwing, "Windows 11").detectDark())
    }

    @Test fun `Windows reads hexadecimal and decimal light preference`() {
        for ((value, expected) in listOf("0x0" to true, "0x1" to false, "0" to true, "1" to false, "0x2" to null)) {
            val runner = FakeRunner(CommandResult(0, "HKEY_CURRENT_USER\\Themes\\Personalize\r\n    AppsUseLightTheme    REG_DWORD    $value\r\n"))
            assertEquals(expected, SystemThemeDetector(runner, "Windows 11").detectDark())
            assertEquals(2, runner.requests.single().timeoutSeconds.toInt())
            assertEquals("reg.exe", runner.requests.single().args.first())
        }
        assertNull(SystemThemeDetector(FakeRunner(CommandResult(1, "not found")), "Windows 10").detectDark())
        assertNull(SystemThemeDetector(FakeRunner(CommandResult(0, "unexpected output")), "Windows 10").detectDark())
    }

    @Test fun `Linux respects explicit GTK appearance and GNOME preference`() {
        val unused = FakeRunner()
        assertEquals(true, SystemThemeDetector(unused, "Linux", mapOf("GTK_THEME" to "Adwaita:dark")).detectDark())
        assertTrue(unused.requests.isEmpty())
        for ((value, expected) in listOf("'prefer-dark'" to true, "'prefer-light'" to false)) {
            assertEquals(expected, SystemThemeDetector(FakeRunner(CommandResult(0, value)), "Linux", emptyMap()).detectDark())
        }
        val legacy = FakeRunner(CommandResult(0, "'default'"), CommandResult(0, "'Adwaita-dark'"))
        assertEquals(true, SystemThemeDetector(legacy, "Linux", emptyMap()).detectDark())
        assertEquals(2, legacy.requests.size)
        assertNull(SystemThemeDetector(FakeRunner(CommandResult(127, "missing"), CommandResult(127, "missing")), "Linux", emptyMap()).detectDark())
    }

    @Test fun `both palettes keep body text and interactive states readable`() {
        for (palette in listOf(StudioPalette.light, StudioPalette.dark)) {
            for (background in listOf(palette.background, palette.surface, palette.input, palette.raised, palette.highlight)) {
                assertTrue(contrast(palette.ink, background) >= 7.0)
                assertTrue(contrast(palette.muted, background) >= 4.5, "Muted text: ${contrast(palette.muted, background)}")
            }
            for (background in listOf(palette.accent, palette.accentHover, palette.accentPressed)) {
                assertTrue(contrast(palette.accentInk, background) >= 4.5, "Primary button text: ${contrast(palette.accentInk, background)}")
            }
            for (tone in listOf(palette.success, palette.error)) {
                assertTrue(contrast(tone, palette.background) >= 4.5)
                assertTrue(contrast(tone, palette.surface) >= 4.5)
            }
            assertTrue(contrast(palette.scrollThumb, palette.input) >= 3.0)
            StudioColor.entries.forEach { assertEquals(255, palette.color(it).alpha) }
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        fun luminance(color: Color): Double {
            fun channel(value: Int): Double = (value / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
        }
        val left = luminance(a); val right = luminance(b)
        return (max(left, right) + 0.05) / (min(left, right) + 0.05)
    }
}
