package dev.hookstudio

import java.awt.Container
import java.awt.Window
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.AbstractButton
import javax.swing.JDialog
import javax.swing.JTextField
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/** Exercised by CI through the packaged launcher and its bundled runtime, with no phone/network access. */
internal fun runDesktopSmokeTest(report: Path) {
    var assertions = 0
    fun verify(value: Boolean, message: String) { check(value) { message }; assertions++ }
    try {
        System.setProperty("apple.awt.application.appearance", "system")
        StudioTheme.initialize()
        Files.createDirectories(report.toAbsolutePath().parent)
        val javaHome = Path.of(System.getProperty("java.home"))
        val java = javaHome.resolve("bin").resolve(if (isWindows()) "java.exe" else "java")
        verify(Files.isRegularFile(java), "Bundled java executable for JADX is missing")
        val runtimeCheck = Shell.execute(CommandRequest(listOf(java.toString(), "-version")))
        verify(runtimeCheck.exitCode == 0, "Bundled Java cannot start external tools: ${runtimeCheck.output}")
        verify(jadxJavaEnvironment(emptyMap())["JAVA_HOME"] == javaHome.toString(), "JADX does not inherit bundled Java")
        verify(jadxJavaEnvironment(mapOf("JAVA_HOME" to "/unavailable-external-java"))["JAVA_HOME"] == javaHome.toString(),
            "Packaged app did not select its tested bundled runtime")
        val unicodeArgument = "中文路径 & literal %PATH% !"
        val argumentCheck = Shell.execute(CommandRequest(listOf(java.toString(), "-cp", System.getProperty("java.class.path"),
            "dev.hookstudio.MainKt", "--argument-probe", unicodeArgument)))
        verify(argumentCheck.exitCode == 0 && argumentCheck.output == unicodeArgument,
            "Bundled Java corrupted Unicode arguments or classpath: ${argumentCheck.output}")
        SwingUtilities.invokeAndWait {
            val frame = HookStudioFrame(checkUpdates = false)
            try {
                fun neutralizePaths(container: Container) {
                    container.components.forEach {
                        if (it is JTextField && it.name == "projectDirectory") it.text = "~/HookStudioProjects"
                        if (it is Container) neutralizePaths(it)
                    }
                }
                neutralizePaths(frame)
                frame.isVisible = true
                verify(frame.iconImage != null, "App icon is missing")
                if (System.getProperty("os.name").startsWith("Mac")) {
                    verify(MacWindowAppearance.isAvailable, "Native macOS appearance bridge failed to load")
                }
                fun buttons(container: Container): List<AbstractButton> = container.components.flatMap {
                    (if (it is AbstractButton) listOf(it) else emptyList()) + (if (it is Container) buttons(it) else emptyList())
                }
                verify(buttons(frame).size >= 6, "Main actions are missing")
                fun snapshot(window: Window, name: String) {
                    window.validate()
                    val content = (window as RootPaneContainer).contentPane
                    val image = BufferedImage(content.width, content.height, BufferedImage.TYPE_INT_RGB)
                    val graphics = image.createGraphics()
                    try { content.printAll(graphics) } finally { graphics.dispose() }
                    verify(ImageIO.write(image, "png", report.resolveSibling("$name.png").toFile()), "PNG writer unavailable")
                }
                for (mode in listOf(StudioThemeMode.LIGHT, StudioThemeMode.DARK)) {
                    StudioTheme.selectMode(mode, persist = false)
                    verify(StudioTheme.isDark == (mode == StudioThemeMode.DARK), "Incorrect palette")
                    verify(frame.background == StudioTheme.background, "Main window theme did not update")
                    snapshot(frame, "main-${mode.name.lowercase()}")
                    var accepted: AppChoice? = null
                    val choices = listOf(AppChoice("示例应用 Example", "dev.hookstudio.example"), AppChoice("工具 Tools", "dev.hookstudio.tools"))
                    val picker = StudioAppPicker(choices, { accepted = it }, {})
                    val dialog = JDialog(frame, "选择手机 App", false)
                    try {
                        StudioTheme.bindWindow(dialog)
                        dialog.contentPane = picker
                        dialog.pack()
                        dialog.isVisible = true
                        verify(dialog.background == StudioTheme.background, "Dialog theme did not update")
                        picker.filterField.text = "example"
                        verify(picker.appList.model.size == 1, "Search did not filter")
                        picker.appList.selectedIndex = 0
                        picker.confirmButton.doClick()
                        verify(accepted == choices[0], "App selection failed")
                        picker.filterField.text = "no-match"
                        verify(picker.appList.model.size == 0 && !picker.confirmButton.isEnabled, "Empty state is incorrect")
                        picker.clearButton.doClick()
                        verify(picker.appList.model.size == 2, "Clear did not restore results")
                        snapshot(dialog, "picker-${mode.name.lowercase()}")
                    } finally { dialog.dispose() }
                }
                StudioTheme.selectMode(StudioThemeMode.SYSTEM, persist = false)
                StudioTheme.updateSystemAppearance(true)
                verify(StudioTheme.isDark, "System dark mode failed")
                StudioTheme.updateSystemAppearance(false)
                verify(!StudioTheme.isDark, "System light mode failed")
            } finally { Window.getWindows().forEach { it.dispose() } }
        }
        Files.writeString(report, """{"status":"passed","version":"${currentVersion()}","assertions":$assertions,"java":"${System.getProperty("java.version")}","arch":"${System.getProperty("os.arch")}","javaHome":"${System.getProperty("java.home").replace("\\", "/")}"}""")
        exitProcess(0)
    } catch (error: Throwable) {
        error.printStackTrace()
        exitProcess(1)
    }
}
