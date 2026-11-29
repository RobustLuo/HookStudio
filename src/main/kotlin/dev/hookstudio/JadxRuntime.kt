package dev.hookstudio

import java.lang.management.ManagementFactory

/** Leave memory for the desktop instead of JADX's default 70% of physical RAM. */
internal fun jadxEnvironment(
    environment: Map<String, String> = System.getenv(),
    memoryBytes: Long = runCatching {
        (ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
    }.getOrDefault(0L)
): Map<String, String> {
    val allOptions = listOf("JAVA_OPTS", "JADX_OPTS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")
        .mapNotNull(environment::get).joinToString(" ")
    val jadxOptions = environment["JADX_OPTS"].orEmpty()
    if (Regex("(?:^|\\s|[\"'])-Xmx\\S+").containsMatchIn(allOptions)) return emptyMap()
    val heapMb = if (memoryBytes > 0) (memoryBytes / (1024L * 1024) * 3 / 8).coerceIn(1024, 6144) else 2048
    return mapOf("JADX_OPTS" to listOf(jadxOptions.trim(), "-Xmx${heapMb}m").filter(String::isNotBlank).joinToString(" "))
}

/** Large multidex packages need raw instructions to avoid retaining enormous analysis graphs. */
internal fun exportDecompilationMode(apkBytes: Long): String =
    if (apkBytes >= 128L * 1024 * 1024) "fallback" else "simple"

/** Packaged applications use their tested runtime; source launches keep the developer Java choice. */
internal fun jadxJavaEnvironment(
    environment: Map<String, String> = System.getenv(),
    javaHome: java.nio.file.Path = java.nio.file.Path.of(System.getProperty("java.home")),
    bundled: Boolean = System.getProperty("jpackage.app-version") != null
): Map<String, String> {
    val result = mutableMapOf<String, String>()
    val javaExecutable = javaHome.resolve("bin").resolve(if (isWindows()) "java.exe" else "java")
    if ((bundled || environment["JAVA_HOME"].isNullOrBlank()) && java.nio.file.Files.isRegularFile(javaExecutable)) {
        result["JAVA_HOME"] = javaHome.toString()
    }
    val allOptions = listOf("JAVA_OPTS", "JADX_OPTS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")
        .mapNotNull(environment::get).joinToString(" ")
    if (!allOptions.contains("-Dfile.encoding=")) {
        result["JDK_JAVA_OPTIONS"] = listOf(environment["JDK_JAVA_OPTIONS"].orEmpty().trim(), "-Dfile.encoding=UTF-8")
            .filter(String::isNotBlank).joinToString(" ")
    }
    return result
}
