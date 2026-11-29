package dev.hookstudio

import java.nio.file.Files
import javax.swing.SwingUtilities

/** Keeps native macOS window chrome in step with the app's resolved palette. */
internal object MacWindowAppearance {
    private val available by lazy {
        if (!System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) false
        else runCatching {
            val resource = checkNotNull(AppResources.open("/native/macos/libhookstudio-appearance.dylib")) {
                "缺少 macOS 窗口外观组件"
            }
            resource.use { input ->
                val directory = Files.createTempDirectory("hookstudio-native-")
                directory.toFile().deleteOnExit()
                val library = directory.resolve("libhookstudio-appearance.dylib")
                library.toFile().deleteOnExit()
                try {
                    Files.copy(input, library)
                    System.load(library.toAbsolutePath().toString())
                } catch (error: Throwable) {
                    runCatching { Files.deleteIfExists(library); Files.deleteIfExists(directory) }
                    throw error
                }
            }
            true
        }.onFailure { System.err.println("macOS 标题栏外观同步不可用：${it.message}") }.getOrDefault(false)
    }
    internal val isAvailable: Boolean get() = available

    private var appliedDark: Boolean? = null

    fun apply(dark: Boolean) {
        check(SwingUtilities.isEventDispatchThread())
        if (available && appliedDark != dark) {
            applyNative(dark)
            appliedDark = dark
        }
    }

    private external fun applyNative(dark: Boolean)
}
