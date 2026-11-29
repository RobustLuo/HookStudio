package dev.hookstudio

import java.nio.file.Files
import kotlin.test.*
import org.junit.After
import org.junit.Test

class ApkRepositoryTest {
    private val root = Files.createTempDirectory("hookstudio-repository-test-")
    @After fun cleanup() = deleteTree(root)

    @Test fun `download complete APK set and remove stale splits`() {
        val fake = FakeAdb().apply {
            paths = listOf("/data/app/test/split_config.en.apk", "/data/app/test/base.apk")
            files = paths.mapIndexed { index, path -> path to apkBytes(seed = index) }.toMap().toMutableMap()
        }
        Files.createDirectory(root.resolve("apk"))
        Files.write(root.resolve("apk/base.apk"), apkBytes(seed = 9))
        Files.write(root.resolve("apk/split-9.apk"), apkBytes(seed = 9))
        val downloaded = ApkRepository(AdbDevice("phone", fake)).download("com.example.app", root)
        assertEquals(listOf("base.apk", "split-1.apk"), downloaded.map { it.fileName.toString() })
        assertContentEquals(fake.files.getValue("/data/app/test/base.apk"), Files.readAllBytes(downloaded[0]))
        assertContentEquals(fake.files.getValue("/data/app/test/split_config.en.apk"), Files.readAllBytes(downloaded[1]))
        assertFalse(Files.exists(root.resolve("apk/split-9.apk")))
        assertEquals(listOf("apk"), Files.list(root).use { it.map { p -> p.fileName.toString() }.toList() })
    }

    @Test fun `second APK failure never publishes incomplete set or overwrites existing files`() {
        val fake = FakeAdb().apply {
            paths = listOf("/data/app/test/base.apk", "/data/app/test/split_config.en.apk")
            files = paths.associateWith { apkBytes() }.toMutableMap()
            deniedPath = paths[1]
        }
        Files.createDirectory(root.resolve("apk"))
        val previous = apkBytes(seed = 42)
        Files.write(root.resolve("apk/base.apk"), previous)
        Files.writeString(root.resolve("target.json"), "old metadata")
        assertFailsWith<IllegalStateException> { ApkRepository(AdbDevice("phone", fake)).download("com.example.app", root) }
        assertContentEquals(previous, Files.readAllBytes(root.resolve("apk/base.apk")))
        assertEquals("old metadata", Files.readString(root.resolve("target.json")))
        assertEquals(listOf("apk", "target.json"), Files.list(root).use { it.map { p -> p.fileName.toString() }.sorted().toList() })
    }

    @Test fun `package update during download leaves previous APK untouched`() {
        val fake = FakeAdb()
        var pathReads = 0
        fake.onPathRead = {
            pathReads++
            if (pathReads == 2) fake.paths = listOf("/data/app/updated/base.apk")
        }
        Files.createDirectory(root.resolve("apk"))
        val previous = apkBytes(seed = 11)
        Files.write(root.resolve("apk/base.apk"), previous)
        val error = assertFailsWith<IllegalStateException> { ApkRepository(AdbDevice("phone", fake)).download("com.example.app", root) }
        assertContains(error.message.orEmpty(), "应用已更新")
        assertContentEquals(previous, Files.readAllBytes(root.resolve("apk/base.apk")))
        assertEquals(1L, Files.list(root).use { it.count() })
    }
}
