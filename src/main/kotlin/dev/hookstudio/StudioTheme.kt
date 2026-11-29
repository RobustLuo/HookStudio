package dev.hookstudio

import java.awt.Color
import java.awt.Font
import java.awt.Window
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import javax.swing.JComponent
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities

internal enum class StudioThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色模式"), DARK("深色模式");

    companion object {
        fun parse(value: String?): StudioThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}

internal enum class StudioColor { BACKGROUND, SURFACE, RAISED, INPUT, LINE, INK, MUTED, ACCENT, ACCENT_INK, HIGHLIGHT, SUCCESS, ERROR }

internal data class StudioPalette(
    val background: Color, val surface: Color, val raised: Color, val input: Color,
    val line: Color, val ink: Color, val muted: Color, val accent: Color,
    val accentInk: Color, val highlight: Color, val success: Color, val error: Color,
    val accentHover: Color, val accentPressed: Color, val scrollThumb: Color
) {
    fun color(role: StudioColor): Color = when (role) {
        StudioColor.BACKGROUND -> background
        StudioColor.SURFACE -> surface
        StudioColor.RAISED -> raised
        StudioColor.INPUT -> input
        StudioColor.LINE -> line
        StudioColor.INK -> ink
        StudioColor.MUTED -> muted
        StudioColor.ACCENT -> accent
        StudioColor.ACCENT_INK -> accentInk
        StudioColor.HIGHLIGHT -> highlight
        StudioColor.SUCCESS -> success
        StudioColor.ERROR -> error
    }

    companion object {
        val dark = StudioPalette(
            Color(0x121823), Color(0x1A2230), Color(0x212C3D), Color(0x141C29),
            Color(0x374559), Color(0xE8EEF8), Color(0xA4B4CA), Color(0x99B6FF),
            Color(0x14223E), Color(0x314462), Color(0x83CDB1), Color(0xF49D9D),
            Color(0xB2C9FF), Color(0x86A7F2), Color(0x6C7D97)
        )
        val light = StudioPalette(
            Color(0xF1F4F9), Color(0xFFFFFF), Color(0xE9EEF7), Color(0xF7F9FC),
            Color(0xCBD5E3), Color(0x1D293D), Color(0x52647D), Color(0x315FBB),
            Color(0xFFFFFF), Color(0xDFE9FC), Color(0x247052), Color(0xB83D48),
            Color(0x2852A6), Color(0x21458F), Color(0x7A8AA2)
        )
    }
}

internal class StudioThemeSettings(private val preferences: Preferences) {
    fun readMode(): StudioThemeMode = StudioThemeMode.parse(runCatching { preferences.get("mode", null) }.getOrNull())
    fun saveMode(mode: StudioThemeMode): Boolean = runCatching {
        preferences.put("mode", mode.name)
        preferences.flush()
    }.isSuccess
}

/** Runs outside the EDT. A failed probe keeps the last known system appearance. */
internal class SystemThemeDetector(
    private val runner: CommandRunner = Shell,
    private val osName: String = System.getProperty("os.name"),
    private val environment: Map<String, String> = System.getenv()
) {
    private fun query(vararg args: String) = runner.execute(CommandRequest(args.toList(), timeoutSeconds = 2))

    fun detectDark(): Boolean? = runCatching {
        when {
            osName.startsWith("Mac", true) -> {
                val result = query("/usr/bin/defaults", "read", "-g", "AppleInterfaceStyle")
                when {
                    result.exitCode == 0 -> result.output.trim().equals("Dark", true)
                    result.exitCode == 1 && result.output.contains("does not exist", true) -> false
                    else -> null
                }
            }
            osName.startsWith("Windows", true) -> {
                val result = query("reg.exe", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme")
                if (result.exitCode != 0) null else {
                    val value = Regex("(?im)^\\s*AppsUseLightTheme\\s+REG_DWORD\\s+(0x[0-9a-f]+|[0-9]+)\\s*$")
                        .find(result.output)?.groupValues?.get(1)
                    val number = if (value?.startsWith("0x", true) == true) value.substring(2).toLongOrNull(16) else value?.toLongOrNull()
                    when (number) { 0L -> true; 1L -> false; else -> null }
                }
            }
            else -> {
                val explicit = environment["GTK_THEME"]?.takeIf { it.isNotBlank() }
                if (explicit != null) explicit.contains("dark", true) else {
                    val result = query("gsettings", "get", "org.gnome.desktop.interface", "color-scheme")
                    when (result.output.trim().trim('\'', '"').takeIf { result.exitCode == 0 }) {
                        "prefer-dark" -> true
                        "prefer-light" -> false
                        else -> {
                            val gtk = query("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme")
                            if (gtk.exitCode == 0 && gtk.output.isNotBlank()) gtk.output.contains("dark", true) else null
                        }
                    }
                }
            }
        }
    }.getOrNull()
}

internal object StudioTheme {
    private const val BINDING_KEY = "hookstudio.themeBinding"
    private val bindings = WeakHashMap<JComponent, Unit>()
    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "hookstudio-appearance").apply { isDaemon = true }
    }
    private val settings by lazy { StudioThemeSettings(Preferences.userRoot().node("dev/hookstudio/appearance")) }
    private val detector = SystemThemeDetector()
    @Volatile var mode = StudioThemeMode.SYSTEM
        private set
    @Volatile var isDark = false
        private set
    @Volatile private var systemDark = false
    @Volatile var palette = StudioPalette.light
        private set
    private var initialized = false

    val background get() = palette.background
    val surface get() = palette.surface
    val raised get() = palette.raised
    val input get() = palette.input
    val line get() = palette.line
    val ink get() = palette.ink
    val muted get() = palette.muted
    val accent get() = palette.accent
    val accentInk get() = palette.accentInk
    val highlight get() = palette.highlight
    val success get() = palette.success
    val error get() = palette.error
    const val radius = 14
    val body = Font(Font.DIALOG, Font.PLAIN, 13)
    val small = body.deriveFont(12f)
    val heading = body.deriveFont(Font.BOLD, 16f)
    val mono = Font(Font.MONOSPACED, Font.PLAIN, 12)

    /** Call on the main thread before constructing windows; native probes never block the EDT. */
    @Synchronized fun initialize() {
        if (initialized) return
        initialized = true
        mode = runCatching { settings.readMode() }.getOrDefault(StudioThemeMode.SYSTEM)
        systemDark = detector.detectDark() ?: false
        isDark = effectiveDark(mode, systemDark)
        palette = if (isDark) StudioPalette.dark else StudioPalette.light
        executor.scheduleWithFixedDelay({
            if (mode == StudioThemeMode.SYSTEM) probeSystem()
        }, 3, 3, TimeUnit.SECONDS)
    }

    fun color(role: StudioColor) = palette.color(role)
    fun effectiveDark(mode: StudioThemeMode, systemDark: Boolean): Boolean = when (mode) {
        StudioThemeMode.SYSTEM -> systemDark
        StudioThemeMode.LIGHT -> false
        StudioThemeMode.DARK -> true
    }

    fun bind(component: JComponent, update: () -> Unit) {
        check(SwingUtilities.isEventDispatchThread())
        bindings[component] = Unit
        @Suppress("UNCHECKED_CAST")
        val updates = component.getClientProperty(BINDING_KEY) as? MutableList<() -> Unit>
            ?: mutableListOf<() -> Unit>().also { component.putClientProperty(BINDING_KEY, it) }
        updates += update
        update()
    }

    fun bindWindow(window: Window) {
        val root = (window as RootPaneContainer).rootPane
        bind(root) {
            window.background = background
            MacWindowAppearance.apply(isDark)
        }
    }

    fun selectMode(value: StudioThemeMode, persist: Boolean = true) {
        check(SwingUtilities.isEventDispatchThread())
        mode = value
        applyPalette()
        if (persist) executor.execute { settings.saveMode(value) }
        if (value == StudioThemeMode.SYSTEM) executor.execute(::probeSystem)
    }

    private fun probeSystem() {
        val detected = detector.detectDark() ?: return
        SwingUtilities.invokeLater { updateSystemAppearance(detected) }
    }

    internal fun updateSystemAppearance(dark: Boolean) {
        check(SwingUtilities.isEventDispatchThread())
        if (systemDark == dark) return
        systemDark = dark
        if (mode == StudioThemeMode.SYSTEM) applyPalette()
    }

    private fun applyPalette() {
        isDark = effectiveDark(mode, systemDark)
        palette = if (isDark) StudioPalette.dark else StudioPalette.light
        // Bindings live on each component; weak keys do not retain closed windows or cell renderers.
        bindings.keys.toList().forEach { component ->
            @Suppress("UNCHECKED_CAST")
            val updates = component.getClientProperty(BINDING_KEY) as? List<() -> Unit>
            updates?.toList()?.forEach { it() }
            component.repaint()
        }
    }
}
