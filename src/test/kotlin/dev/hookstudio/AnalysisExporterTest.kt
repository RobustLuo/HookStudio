package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.zip.ZipFile
import kotlin.test.*
import org.junit.After
import org.junit.Test

class AnalysisExporterTest {
    private val root = Files.createTempDirectory("hookstudio-export-test-")
    private val project = Files.createDirectory(root.resolve("project"))
    private val output = root.resolve("exports")
    private val now = LocalDateTime.of(2026, 11, 28, 18, 12, 0)

    @After fun cleanup() = deleteTree(root)

    private fun write(name: String, bytes: ByteArray): Path {
        val path = project.resolve(name)
        Files.createDirectories(path.parent)
        return Files.write(path, bytes)
    }

    private fun request(name: String = "hookWeiChat"): AnalysisExportRequest {
        write("apk/base.apk", apkBytes())
        write("apk/split_config.apk", apkBytes())
        write("decompiled/sources/example/Main.java", "class Main { /* 中文 */ }".toByteArray())
        write("decompiled/resources/res/layout/main.xml", "<View />".toByteArray())
        write("target.json", "{\"package\":\"com.example.app\"}".toByteArray())
        val revision = apkSetRevision(project.resolve("apk"))
        write("decompiled/.apk-revision", revision.toByteArray())
        return AnalysisExportRequest(project, output, "com.example.app", AppNames(defaultLabel = "示例 App"), name, revision)
    }

    private fun originalFiles(): Map<String, ByteArray> = Files.walk(project).use { paths ->
        paths.filter(Files::isRegularFile).toList().associate {
            project.relativize(it).joinToString("/") to Files.readAllBytes(it)
        }
    }

    @Test fun `custom filename is independent of class method and package syntax`() {
        for (name in listOf("hookWeiChat", "我的微信 分析", "v1.2-export")) {
            assertEquals(name, exportFileName(name, "auto"))
            assertEquals(name, exportFileName("$name.ZIP", "auto"))
            assertEquals(name, exportFileName("$name.txt", "auto"))
        }
        assertEquals("auto", exportFileName("  ", "auto"))
    }

    @Test fun `unsafe filenames are rejected`() {
        for (name in listOf("..", ".", "../escape", "a/b", "a\\b", "a:b", "a?b", "a\nb", "NUL", "con.txt", "COM1.log", "LPT9", "end.", "汉".repeat(61))) {
            assertFailsWith<IllegalArgumentException>(name) { exportFileName(name, "auto") }
        }
    }

    @Test fun `archive preserves every original byte path split and empty directory`() {
        val request = request()
        write("notes/no-extension", "notes\n".toByteArray())
        write("assets/icon.bin", byteArrayOf(0, 1, 2, -1))
        Files.createDirectories(project.resolve("extra/empty"))
        val originals = originalFiles()
        val result = AnalysisExporter().export(request, now)
        assertEquals("hookWeiChat", result.directory.fileName.toString())
        assertEquals("hookWeiChat.zip", result.archive.fileName.toString())
        assertEquals(originals.size, result.fileCount)
        assertEquals(1, result.sourceCount)
        assertEquals(1, result.resourceCount)
        assertEquals(setOf("hookWeiChat.zip"), Files.list(result.directory).use { p -> p.map { it.fileName.toString() }.toList().toSet() })
        ZipFile(result.archive.toFile()).use { zip ->
            originals.forEach { (name, bytes) ->
                val entry = assertNotNull(zip.getEntry(name), name)
                assertContentEquals(bytes, zip.getInputStream(entry).use { it.readBytes() }, name)
            }
            assertTrue(assertNotNull(zip.getEntry("extra/empty/")).isDirectory)
            val index = zip.getInputStream(zip.getEntry("_HookStudio/file-index.tsv")).reader().readText()
            originals.forEach { (name, bytes) ->
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                assertTrue(index.lineSequence().any { it == "$name\t${bytes.size}\t$hash" }, name)
            }
            val info = zip.getInputStream(zip.getEntry("_HookStudio/analysis-info.json")).reader().readText()
            assertTrue(info.contains("\"containsAllProjectFiles\": true"))
            assertTrue(info.contains("\"fileCount\": ${originals.size}"))
            val generated = zip.entries().asSequence().filterNot { it.isDirectory || it.name in originals }.map { it.name }.toSet()
            assertEquals(setOf("_HookStudio/file-index.tsv", "_HookStudio/analysis-info.json", "_HookStudio/AI_PROMPT.md"), generated)
            assertTrue(info.contains("\"exportFormat\": \"zip\""))
            assertNotNull(zip.getEntry("_HookStudio/AI_PROMPT.md"))
        }
    }

    @Test fun `ZIP alone preserves large text UTF16 empty extensionless and binary files`() {
        val request = request("我的整合.txt")
        val large = "超长源码 abcdefghijklmnopqrstuvwxyz\n".repeat(40_000) + "END_OF_LARGE_FILE"
        write("decompiled/sources/Large.java", large.toByteArray())
        write("notes/utf16.txt", "UTF16 中文完结".toByteArray(Charsets.UTF_16))
        write("notes/empty", byteArrayOf())
        write("notes/README", "extensionless included".toByteArray())
        write("assets/binary.dat", byteArrayOf(0, 66, 73, 78, 0))
        write("assets/invalid-utf8.bin", byteArrayOf(-61, 40))
        val originals = originalFiles()
        val result = AnalysisExporter().export(request, now)
        assertEquals("我的整合.zip", result.archive.fileName.toString())
        assertEquals(listOf(result.archive), Files.list(result.directory).use { it.toList() })
        ZipFile(result.archive.toFile()).use { zip ->
            originals.forEach { (name, bytes) ->
                assertContentEquals(bytes, zip.getInputStream(assertNotNull(zip.getEntry(name))).use { it.readBytes() }, name)
            }
            assertNull(zip.getEntry("_HookStudio/我的整合.txt"))
            val prompt = zip.getInputStream(zip.getEntry("_HookStudio/AI_PROMPT.md")).reader().readText()
            assertFalse(prompt.contains("整合 TXT"))
            assertFalse(prompt.contains(".txt"))
        }
    }

    @Test fun `repeated exports keep previous archives intact`() {
        val request = request()
        val first = AnalysisExporter().export(request, now)
        val saved = Files.readAllBytes(first.archive)
        val second = AnalysisExporter().export(request, now)
        assertEquals("hookWeiChat (1)", second.directory.fileName.toString())
        assertContentEquals(saved, Files.readAllBytes(first.archive))
        assertTrue(Files.isRegularFile(second.archive))
    }

    @Test fun `blank name creates a readable automatic name`() {
        val result = AnalysisExporter().export(request(""), now)
        assertEquals("示例 App-20261128-181200", result.directory.fileName.toString())
    }

    @Test fun `old decompilation and changed APK cannot be exported as current`() {
        val request = request()
        write("decompiled/.apk-revision", "stale".toByteArray())
        assertFailsWith<IllegalStateException> { AnalysisExporter().export(request, now) }
        write("decompiled/.apk-revision", request.apkRevision.toByteArray())
        write("apk/base.apk", byteArrayOf(1, 2, 3))
        assertFailsWith<IllegalStateException> { AnalysisExporter().export(request, now) }
        assertEquals(0L, Files.list(output).use { it.count() })
    }

    @Test fun `output inside project including through symlink is rejected`() {
        val request = request()
        assertFailsWith<IllegalArgumentException> { AnalysisExporter().export(request.copy(outputDirectory = project.resolve("export")), now) }
        val alias = Files.createSymbolicLink(root.resolve("alias"), project)
        assertFailsWith<IllegalArgumentException> { AnalysisExporter().export(request.copy(outputDirectory = alias.resolve("export")), now) }
    }

    @Test fun `symlinks cannot silently omit or import unrelated files`() {
        val request = request()
        Files.createSymbolicLink(project.resolve("linked"), root)
        assertFailsWith<IllegalStateException> { AnalysisExporter().export(request, now) }
        assertEquals(0L, Files.list(output).use { it.count() })
    }

    @Test fun `interrupted export cleans staging and preserves previous result`() {
        val request = request()
        val first = AnalysisExporter().export(request, now)
        val before = Files.readAllBytes(first.archive)
        assertFailsWith<IllegalStateException> {
            AnalysisExporter { if (it.startsWith("正在整合")) error("simulated failure") }.export(request, now)
        }
        assertContentEquals(before, Files.readAllBytes(first.archive))
        assertEquals(listOf(first.directory), Files.list(output).use { it.toList() })
    }

    @Test fun `changed input during export is rejected and unpublished`() {
        val request = request()
        assertFailsWith<IllegalStateException> {
            AnalysisExporter { if (it.startsWith("正在校验整合包")) write("new-file.txt", "added".toByteArray()) }.export(request, now)
        }
        assertEquals(0L, Files.list(output).use { it.count() })
    }

    @Test fun `partial decompilation is labelled in metadata prompt and log`() {
        val request = request()
        write("decompiled/.jadx-incomplete", "JADX 部分方法存在错误".toByteArray())
        val logs = mutableListOf<String>()
        val result = AnalysisExporter(logs::add).export(request, now)
        assertTrue(logs.any { it.contains("部分方法存在错误") })
        ZipFile(result.archive.toFile()).use { zip ->
            val info = zip.getInputStream(zip.getEntry("_HookStudio/analysis-info.json")).reader().readText()
            val prompt = zip.getInputStream(zip.getEntry("_HookStudio/AI_PROMPT.md")).reader().readText()
            assertTrue(info.contains("\"decompilationComplete\": false"))
            assertTrue(info.contains("JADX 部分方法存在错误"))
            assertTrue(prompt.contains("部分方法存在错误"))
        }
    }

    @Test fun `fast decompilation mode is disclosed in manifest and prompt`() {
        val request = request()
        write("decompiled/.jadx-mode", "simple".toByteArray())
        val result = AnalysisExporter().export(request, now)
        ZipFile(result.archive.toFile()).use { zip ->
            val info = zip.getInputStream(zip.getEntry("_HookStudio/analysis-info.json")).reader().readText()
            val prompt = zip.getInputStream(zip.getEntry("_HookStudio/AI_PROMPT.md")).reader().readText()
            assertTrue(info.contains("\"decompilationMode\": \"simple\""))
            assertTrue(prompt.contains("可能包含 goto"))
        }
    }

    @Test fun `raw instruction exports do not claim compilable Java source`() {
        val request = request()
        write("decompiled/.jadx-mode", "fallback".toByteArray())
        val result = AnalysisExporter().export(request, now)
        ZipFile(result.archive.toFile()).use { zip ->
            val info = zip.getInputStream(zip.getEntry("_HookStudio/analysis-info.json")).reader().readText()
            assertTrue(info.contains("\"decompilationMode\": \"fallback\""))
            val prompt = zip.getInputStream(zip.getEntry("_HookStudio/AI_PROMPT.md")).reader().readText()
            assertTrue(prompt.contains("不是可编译的 Java 源码"))
        }
    }

    @Test fun `resource-only packages can export every available file`() {
        val request = request()
        deleteTree(project.resolve("decompiled/sources"))
        val result = AnalysisExporter().export(request, now)
        assertEquals(0, result.sourceCount)
        assertEquals(1, result.resourceCount)
    }

    @Test fun `metadata namespace cannot overwrite project files`() {
        val request = request()
        write("_HookStudio/analysis-info.json", "original metadata".toByteArray())
        val result = AnalysisExporter().export(request, now)
        ZipFile(result.archive.toFile()).use { zip ->
            assertEquals("original metadata", zip.getInputStream(zip.getEntry("_HookStudio/analysis-info.json")).reader().readText())
            assertNotNull(zip.getEntry("_HookStudio-2/analysis-info.json"))
        }
    }
}
