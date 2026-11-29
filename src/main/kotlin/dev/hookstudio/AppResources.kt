package dev.hookstudio

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

/** Read directly from the code-source JAR if a !/ installation path breaks JAR URLs. */
internal object AppResources {
    fun open(name: String): InputStream? {
        val entry = name.removePrefix("/")
        require(entry.split('/').none { it == ".." } && !entry.startsWith('/')) { "Invalid resource name" }
        val source = runCatching { Path.of(javaClass.protectionDomain.codeSource.location.toURI()) }.getOrNull()
        if (source != null && Files.isRegularFile(source)) {
            return JarFile(source.toFile()).use { jar ->
                jar.getJarEntry(entry)?.let { item ->
                    require(item.size in 0..(16 * 1024 * 1024)) { "Resource exceeds size limit: $name" }
                    ByteArrayInputStream(jar.getInputStream(item).use { it.readBytes() })
                }
            }
        }
        return javaClass.getResourceAsStream("/$entry")
    }
}
