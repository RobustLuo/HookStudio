package dev.hookstudio

import java.nio.file.Files
import kotlin.test.*
import org.junit.After
import org.junit.Test

class WorkspaceTest {
    private val root = Files.createTempDirectory("hookstudio-workspace-test-")
    @After fun cleanup() = deleteTree(root)

    @Test fun `APK fingerprint detects same size replacement and split removal`() {
        val apkDir = Files.createDirectory(root.resolve("apk"))
        Files.write(apkDir.resolve("base.apk"), byteArrayOf(1, 2, 3))
        Files.write(apkDir.resolve("split-1.apk"), byteArrayOf(4, 5, 6))
        val first = apkSetRevision(apkDir)
        assertEquals(first, apkSetRevision(apkDir))
        Files.write(apkDir.resolve("base.apk"), byteArrayOf(3, 2, 1))
        val replacement = apkSetRevision(apkDir)
        assertNotEquals(first, replacement)
        Files.delete(apkDir.resolve("split-1.apk"))
        assertNotEquals(replacement, apkSetRevision(apkDir))
    }

    @Test fun `non APK files do not change revision`() {
        Files.write(root.resolve("base.apk"), apkBytes())
        val before = apkSetRevision(root)
        Files.writeString(root.resolve("notes.txt"), "notes")
        assertEquals(before, apkSetRevision(root))
    }

    @Test fun `failed directory publish restores previous result`() {
        val old = Files.createDirectory(root.resolve("decompiled"))
        Files.writeString(old.resolve("old.java"), "previous source")
        assertFails { publishDirectory(root.resolve("nonexistent-stage"), old) }
        assertEquals("previous source", Files.readString(old.resolve("old.java")))
        assertEquals(1L, Files.list(root).use { it.count() })
    }

    @Test fun `successful directory publish removes files deleted in new version`() {
        val old = Files.createDirectory(root.resolve("decompiled"))
        Files.writeString(old.resolve("removed.java"), "old")
        val stage = Files.createDirectory(root.resolve("stage"))
        Files.writeString(stage.resolve("new.java"), "new")
        publishDirectory(stage, old)
        assertFalse(Files.exists(old.resolve("removed.java")))
        assertEquals("new", Files.readString(old.resolve("new.java")))
        assertEquals(1L, Files.list(root).use { it.count() })
    }
}
