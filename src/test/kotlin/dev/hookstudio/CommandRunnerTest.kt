package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class CommandRunnerTest {
    private val root = Files.createTempDirectory("hookstudio-command-test-")
    private val java = Path.of(System.getProperty("java.home"), "bin", if (isWindows()) "java.exe" else "java").toString()

    @Before fun compileFixture() {
        val source = root.resolve("CommandFixture.java")
        Files.writeString(source, """
            public class CommandFixture {
                public static void main(String[] args) throws Exception {
                    switch (args[0]) {
                        case "output":
                            System.out.print("first\rprogress\r");
                            System.err.println("error details");
                            System.exit(7);
                            break;
                        case "binary":
                            for (int i=0; i<256; i++) System.out.write(i);
                            System.out.flush();
                            System.err.println("binary diagnostic");
                            break;
                        case "large":
                            for (int i=0; i<400000; i++) System.out.print("x");
                            System.out.println("tail marker");
                            break;
                        case "sleep": Thread.sleep(30000); break;
                        case "arguments":
                            for (int i=1; i<args.length; i++) {
                                System.out.write(("[" + args[i] + "]\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                System.out.println(java.util.Arrays.toString(args[i].codePoints().toArray()));
                            }
                            break;
                        case "environment": System.out.print(System.getenv("HOOKSTUDIO_TEST_ENV")); break;
                    }
                }
            }
        """.trimIndent())
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, source.toString()))
    }
    @After fun cleanup() = deleteTree(root)

    private fun request(mode: String, output: Path? = null, timeout: Long = 10) =
        CommandRequest(listOf(java, "-cp", root.toString(), "CommandFixture", mode), timeout, output)

    @Test fun `preserve exit status diagnostic and carriage return progress`() {
        val result = Shell.execute(request("output"))
        assertEquals(7, result.exitCode)
        assertContains(result.output, "first\nprogress")
        assertContains(result.output, "error details")
    }

    @Test fun `live output receives carriage return progress and final unterminated text`() {
        val lines = mutableListOf<String>()
        val result = Shell.execute(request("output").copy(onOutputLine = lines::add))
        assertEquals(7, result.exitCode)
        assertEquals(listOf("first", "progress", "error details"), lines)
        lines.clear()
        val environment = request("environment").copy(environment = mapOf("HOOKSTUDIO_TEST_ENV" to "final"), onOutputLine = lines::add)
        assertEquals(0, Shell.execute(environment).exitCode)
        assertEquals(listOf("final"), lines)
    }

    @Test fun `streamed output stays bounded for very long lines`() {
        val lines = mutableListOf<String>()
        val result = Shell.execute(request("large").copy(onOutputLine = lines::add))
        assertEquals(0, result.exitCode)
        assertTrue(lines.all { it.length <= 8192 })
        assertEquals("x".repeat(400000) + "tail marker", lines.joinToString(""))
    }

    @Test fun `failed live output handler terminates child and reports failure`() {
        val result = Shell.execute(request("large").copy(onOutputLine = { error("disk write failed") }))
        assertEquals(125, result.exitCode)
        assertContains(result.output, "disk write failed")
    }

    @Test fun `binary stdout never merges stderr or converts bytes to text`() {
        val target = root.resolve("binary output.bin")
        val result = Shell.execute(request("binary", target))
        assertEquals(0, result.exitCode)
        assertEquals("binary diagnostic", result.output)
        assertContentEquals(ByteArray(256) { it.toByte() }, Files.readAllBytes(target))
    }

    @Test fun `large output is bounded but retains last error`() {
        val result = Shell.execute(request("large"))
        assertEquals(0, result.exitCode)
        assertTrue(result.output.length < 270_000)
        assertContains(result.output, "较早输出已省略")
        assertContains(result.output, "tail marker")
    }

    @Test fun `timeout returns explicit failure and terminates process`() {
        val started = System.nanoTime()
        val result = Shell.execute(request("sleep", timeout = 1))
        assertEquals(124, result.exitCode)
        assertContains(result.output, "命令超时")
        assertTrue((System.nanoTime() - started) / 1_000_000_000 < 8)
    }

    @Test fun `environment overrides remain scoped to child process`() {
        val result = Shell.execute(request("environment").copy(environment = mapOf("HOOKSTUDIO_TEST_ENV" to "value with spaces")))
        assertEquals(0, result.exitCode)
        assertEquals("value with spaces", result.output)
        assertNull(System.getenv("HOOKSTUDIO_TEST_ENV"))
    }

    @Test fun `missing executable has actionable diagnostic`() {
        val result = Shell.execute(CommandRequest(listOf(root.resolve("does-not-exist").toString())))
        assertEquals(127, result.exitCode)
        assertContains(result.output, "无法执行")
    }
    @Test fun `Windows batch launcher handles spaces Unicode and shell characters`() {
        org.junit.Assume.assumeTrue("Windows batch execution", isWindows())
        val directory = Files.createDirectories(root.resolve("JADX 中文 & %PATH% !"))
        val batch = directory.resolve("fixture.bat")
        val script = root.resolve("BatchArguments.ps1")
        Files.writeString(script, """
            [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding
            foreach (${'$'}value in ${'$'}args) { [Console]::WriteLine('[' + ${'$'}value + ']') }
            exit 7
        """.trimIndent())
        Files.writeString(batch, "@echo off\r\npowershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"%HOOKSTUDIO_TEST_SCRIPT%\" %*\r\nexit /b %errorlevel%\r\n")
        val result = Shell.execute(CommandRequest(listOf(batch.toString(), "source 中文 & files", "literal %PATH% ! argument"), environment = mapOf("HOOKSTUDIO_TEST_SCRIPT" to script.toString())))
        assertEquals(7, result.exitCode, result.output)
        assertContains(result.output, "[source 中文 & files]")
        assertContains(result.output, "[literal %PATH% ! argument]")
    }

}
