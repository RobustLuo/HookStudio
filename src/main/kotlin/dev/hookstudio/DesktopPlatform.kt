package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import javax.swing.filechooser.FileSystemView

/** Locate tools even when a graphical launcher inherits a minimal PATH. */
internal fun findTool(
    command: String,
    osName: String = System.getProperty("os.name"),
    environment: Map<String, String> = System.getenv(),
    home: Path = Path.of(System.getProperty("user.home"))
): String? {
    val windows = osName.startsWith("Windows", true)
    val names = if (windows) listOf("$command.exe", "$command.bat", "$command.cmd", command) else listOf(command)
    fun path(value: String): Path? = runCatching { Path.of(value) }.getOrNull()
    val directories = environment.entries.firstOrNull { it.key.equals("PATH", windows) }?.value
        ?.split(if (windows) ';' else ':').orEmpty()
        .map { it.trim().removeSurrounding("\"") }.filter(String::isNotBlank).mapNotNull(::path).toMutableList()
    val sdkRoots = listOfNotNull(environment["ANDROID_HOME"], environment["ANDROID_SDK_ROOT"]).mapNotNull(::path).toMutableList()
    if (windows) {
        environment["LOCALAPPDATA"]?.let { path(it)?.resolve("Android/Sdk")?.let(sdkRoots::add) }
        sdkRoots.add(home.resolve("AppData/Local/Android/Sdk"))
    } else {
        sdkRoots.add(home.resolve("Library/Android/sdk"))
        sdkRoots.add(home.resolve("Android/Sdk"))
        directories.addAll(listOf(home.resolve(".local/bin"), Path.of("/opt/homebrew/bin"), Path.of("/usr/local/bin"), Path.of("/usr/bin"), Path.of("/snap/bin")))
    }
    if (command.equals("adb", true)) directories.addAll(sdkRoots.distinct().map { it.resolve("platform-tools") })
    if (command.equals("aapt", true)) sdkRoots.distinct().forEach { sdk ->
        val buildTools = sdk.resolve("build-tools")
        if (Files.isDirectory(buildTools)) runCatching {
            Files.list(buildTools).use { entries ->
                directories.addAll(entries.filter { Files.isDirectory(it) }.sorted(Comparator.reverseOrder()).toList())
            }
        }
    }
    if (command.equals("jadx", true)) directories.addAll(listOf(home.resolve("jadx/bin"), home.resolve("Downloads/jadx/bin"), home.resolve("Applications/jadx/bin")))
    return directories.distinct().asSequence().flatMap { dir -> names.asSequence().map(dir::resolve) }
        .firstOrNull { Files.isRegularFile(it) && (windows || Files.isExecutable(it)) }?.toString()
}

/** Respect redirected Windows desktops and localized XDG desktops without executing configuration. */
internal fun desktopDirectory(
    osName: String = System.getProperty("os.name"),
    home: Path = Path.of(System.getProperty("user.home")),
    environment: Map<String, String> = System.getenv(),
    windowsDesktop: () -> Path? = { runCatching { FileSystemView.getFileSystemView().homeDirectory.toPath() }.getOrNull() }
): Path {
    if (osName.startsWith("Windows", true)) return windowsDesktop()?.takeIf { it.isAbsolute } ?: home.resolve("Desktop")
    if (!osName.startsWith("Mac", true)) {
        val config = environment["XDG_CONFIG_HOME"]?.let { runCatching { Path.of(it) }.getOrNull() }
            ?.takeIf { it.isAbsolute } ?: home.resolve(".config")
        val value = runCatching { Files.readAllLines(config.resolve("user-dirs.dirs")) }.getOrDefault(emptyList())
            .mapNotNull { Regex("^\\s*XDG_DESKTOP_DIR=\"([^\"]*)\"\\s*(?:#.*)?$").matchEntire(it)?.groupValues?.get(1) }.lastOrNull()
        if (value != null) {
            val expanded = value.replace("\${HOME}", home.toString()).replace("\$HOME", home.toString())
            if ('$' !in expanded && '`' !in expanded) runCatching { Path.of(expanded) }.getOrNull()
                ?.takeIf { it.isAbsolute }?.let { return it.normalize() }
        }
    }
    return home.resolve("Desktop")
}
