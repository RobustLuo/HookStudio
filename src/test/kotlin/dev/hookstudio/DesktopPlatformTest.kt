package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import org.junit.After
import org.junit.Test
import kotlin.test.*

class DesktopPlatformTest {
    private val root = Files.createTempDirectory("hookstudio-platform-中文 空格-")
    @After fun cleanup() = deleteTree(root)

    private fun tool(directory: Path, name: String): Path {
        Files.createDirectories(directory)
        return Files.writeString(directory.resolve(name), "fixture").apply { toFile().setExecutable(true) }
    }

    @Test fun `Windows tools support quoted Path with spaces and SDK fallback`() {
        val bin = root.resolve("Program Files/platform-tools")
        val adb = tool(bin, "adb.exe")
        assertEquals(adb.toString(), findTool("adb", "Windows 11", mapOf("Path" to "\"$bin\""), root))
        val jadx = tool(root.resolve("jadx/bin"), "jadx.bat")
        assertEquals(jadx.toString(), findTool("jadx", "Windows 11", emptyMap(), root))
        val sdkAdb = tool(root.resolve("SDK/platform-tools"), "adb.exe")
        assertEquals(sdkAdb.toString(), findTool("adb", "Windows 11", mapOf("ANDROID_SDK_ROOT" to root.resolve("SDK").toString()), root))
    }

    @Test fun `Unix tools support explicit PATH and Android SDK locations`() {
        val os = System.getProperty("os.name")
        val jadx = tool(root.resolve("tools with spaces"), if (isWindows()) "jadx.bat" else "jadx")
        assertEquals(jadx.toString(), findTool("jadx", os, mapOf("PATH" to jadx.parent.toString()), root))
        val adb = tool(root.resolve("Android/Sdk/platform-tools"), if (isWindows()) "adb.exe" else "adb")
        // Explicit PATH takes precedence over system tools installed on the test machine.
        assertEquals(adb.toString(), findTool("adb", os, mapOf("PATH" to adb.parent.toString()), root))
    }

    @Test fun `macOS desktop remains under the user home`() {
        assertEquals(root.resolve("Desktop"), desktopDirectory("Mac OS X", root, emptyMap()) { error("Windows API should not run") })
    }

    @Test fun `Windows desktop respects redirected OneDrive location and safe fallback`() {
        val redirected = root.resolve("OneDrive/桌面")
        assertEquals(redirected, desktopDirectory("Windows 11", root, emptyMap()) { redirected })
        assertEquals(root.resolve("Desktop"), desktopDirectory("Windows 11", root, emptyMap()) { null })
    }

    @Test fun `Linux honors localized desktop and custom config directory`() {
        val config = root.resolve("custom-config")
        Files.createDirectories(config)
        Files.writeString(config.resolve("user-dirs.dirs"), "# localized desktop\nXDG_DESKTOP_DIR=\"\$HOME/桌面\"\n")
        assertEquals(root.resolve("桌面"), desktopDirectory("Linux", root, mapOf("XDG_CONFIG_HOME" to config.toString())))
        Files.writeString(config.resolve("user-dirs.dirs"), "XDG_DESKTOP_DIR=\"\${HOME}/工作 桌面\"\n")
        assertEquals(root.resolve("工作 桌面"), desktopDirectory("Linux", root, mapOf("XDG_CONFIG_HOME" to config.toString())))
    }

    @Test fun `Linux never executes configuration substitutions or accepts relative destinations`() {
        val config = root.resolve(".config")
        Files.createDirectories(config)
        for (value in listOf("\$(touch /tmp/should-not-run)", "relative/path", "\$OTHER/path", "`echo path`")) {
            Files.writeString(config.resolve("user-dirs.dirs"), "XDG_DESKTOP_DIR=\"$value\"\n")
            assertEquals(root.resolve("Desktop"), desktopDirectory("Linux", root, emptyMap()))
        }
    }
}
