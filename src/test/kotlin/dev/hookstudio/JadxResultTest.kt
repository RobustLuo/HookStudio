package dev.hookstudio

import java.nio.file.Files
import kotlin.test.*
import org.junit.After
import org.junit.Test

class JadxResultTest {
    private val root = Files.createTempDirectory("hookstudio-jadx-test-")
    @After fun cleanup() = deleteTree(root)
    private fun source() {
        Files.createDirectories(root.resolve("sources"))
        Files.writeString(root.resolve("sources/Main.java"), "class Main {}")
    }

    @Test fun `successful processing requires actual generated files`() {
        assertFailsWith<IllegalStateException> { checkJadxResult(root, CommandResult(0, "done")) }
        source()
        assertEquals(0, checkJadxResult(root, CommandResult(0, "done")))
    }

    @Test fun `known completed with errors status is explicit and retains count`() {
        source()
        assertEquals(27, checkJadxResult(root, CommandResult(3, "ERROR - finished with errors, count: 27\n")))
        assertEquals(27, checkJadxResult(root, CommandResult(0, "ERROR - finished with errors, count: 27\n")))
    }

    @Test fun `crash timeout argument error and unexplained exit cannot publish partial output`() {
        source()
        for (code in listOf(1, 2, 3, 124, 125, 127, 143)) {
            assertFailsWith<IllegalStateException>("exit $code") { checkJadxResult(root, CommandResult(code, "Process error")) }
        }
        assertFailsWith<IllegalStateException> { checkJadxResult(root, CommandResult(124, "finished with errors, count: 3")) }
    }

    @Test fun `resource-only packages are valid output`() {
        Files.createDirectories(root.resolve("resources"))
        Files.writeString(root.resolve("resources/AndroidManifest.xml"), "<manifest />")
        assertEquals(0, checkJadxResult(root, CommandResult(0, "done")))
    }

    @Test fun `completed with errors cannot publish empty output`() {
        assertFailsWith<IllegalStateException> { checkJadxResult(root, CommandResult(3, "finished with errors, count: 7")) }
    }
}
