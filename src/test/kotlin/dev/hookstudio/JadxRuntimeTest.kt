package dev.hookstudio

import kotlin.test.*
import org.junit.Test

class JadxRuntimeTest {
    private val gb = 1024L * 1024 * 1024
    @Test fun `default heap leaves room for other desktop applications`() {
        assertEquals("-Xmx6144m", jadxEnvironment(emptyMap(), 16 * gb)["JADX_OPTS"])
        assertEquals("-Xmx3072m", jadxEnvironment(emptyMap(), 8 * gb)["JADX_OPTS"])
        assertEquals("-Xmx1536m", jadxEnvironment(emptyMap(), 4 * gb)["JADX_OPTS"])
        assertEquals("-Xmx6144m", jadxEnvironment(emptyMap(), 64 * gb)["JADX_OPTS"])
        assertEquals("-Xmx2048m", jadxEnvironment(emptyMap(), 0)["JADX_OPTS"])
    }
    @Test fun `user heap choice is preserved in either launcher environment variable`() {
        for (key in listOf("JAVA_OPTS", "JADX_OPTS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")) {
            assertEquals(emptyMap(), jadxEnvironment(mapOf(key to "-Dfile.encoding=UTF-8 -Xmx6g"), 16 * gb))
            assertEquals(emptyMap(), jadxEnvironment(mapOf(key to "\"-Xmx2g\""), 16 * gb))
        }
    }
    @Test fun `large APK exports select raw instructions instead of expensive analysis graphs`() {
        assertEquals("simple", exportDecompilationMode(0))
        assertEquals("simple", exportDecompilationMode(128L * 1024 * 1024 - 1))
        assertEquals("fallback", exportDecompilationMode(128L * 1024 * 1024))
        assertEquals("fallback", exportDecompilationMode(273L * 1024 * 1024))
    }
    @Test fun `unrelated JVM options remain intact`() {
        assertEquals("-Dfile.encoding=UTF-8 -Xmx6144m", jadxEnvironment(mapOf("JADX_OPTS" to "-Dfile.encoding=UTF-8"), 16 * gb)["JADX_OPTS"])
    }
    @Test fun `JADX inherits available runtime and UTF8 without overriding user configuration`() {
        val home = java.nio.file.Path.of(System.getProperty("java.home"))
        val defaults = jadxJavaEnvironment(emptyMap(), home)
        assertEquals(home.toString(), defaults["JAVA_HOME"])
        assertEquals("-Dfile.encoding=UTF-8", defaults["JDK_JAVA_OPTIONS"])
        val user = mapOf("JAVA_HOME" to "/custom/jdk", "JDK_JAVA_OPTIONS" to "-Dfile.encoding=GBK")
        assertEquals(emptyMap(), jadxJavaEnvironment(user, home, bundled = false))
        assertEquals(mapOf("JAVA_HOME" to home.toString()), jadxJavaEnvironment(user, home, bundled = true))
        assertEquals("-Dtest=true -Dfile.encoding=UTF-8", jadxJavaEnvironment(mapOf("JDK_JAVA_OPTIONS" to "-Dtest=true"), home)["JDK_JAVA_OPTIONS"])
        assertNull(jadxJavaEnvironment(emptyMap(), home.resolve("missing-runtime"))["JAVA_HOME"])
    }

}
