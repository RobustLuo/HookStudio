package dev.hookstudio

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.*
import org.junit.After
import org.junit.Test

internal class FakeAdb : CommandRunner {
    val requests = mutableListOf<CommandRequest>()
    var devices = "List of devices attached\nphone\tdevice product:test model:Test transport_id:1\n"
    var paths = listOf("/data/app/~~random==/com.example.app-id==/base.apk")
    var files = paths.associateWith { apkBytes() }.toMutableMap()
    var failPull = false
    var truncatedSuccess = false
    var failChunkAt: Long? = null
    var transientChunkFailures = 0
    var chunkCalls = 0
    var deniedPath: String? = null
    var onPathRead: (() -> Unit)? = null

    override fun execute(request: CommandRequest): CommandResult {
        requests += request
        if (request.args == listOf("adb", "devices", "-l")) return CommandResult(0, devices)
        check(request.args.take(3) == listOf("adb", "-s", "phone")) { "Device was not bound: ${request.args}" }
        val args = request.args.drop(3)
        return when {
            args.take(3) == listOf("shell", "pm", "path") -> {
                onPathRead?.invoke()
                CommandResult(0, paths.joinToString("\r\n") { "package:$it" })
            }
            args.take(2) == listOf("shell", "stat") -> {
                val remote = args.last().removeSurrounding("'").replace("'\"'\"'", "'")
                CommandResult(0, files.getValue(remote).size.toString())
            }
            args.first() == "wait-for-device" -> CommandResult(0, "")
            args.first() == "pull" -> {
                val remote = args[args.lastIndex - 1]
                when {
                    remote == deniedPath -> CommandResult(1, "adb: error: Permission denied")
                    failPull -> CommandResult(1, "[  0%] $remote")
                    else -> {
                        val data = files.getValue(remote)
                        Files.write(Path.of(args.last()), if (truncatedSuccess) data.copyOf(17) else data)
                        CommandResult(0, "1 file pulled")
                    }
                }
            }
            args.first() == "exec-out" -> {
                chunkCalls++
                val command = args[1]
                val remote = Regex("if='(.*?)' bs=").find(command)!!.groupValues[1]
                val block = Regex("bs=(\\d+)").find(command)!!.groupValues[1].toInt()
                val offset = Regex("skip=(\\d+)").find(command)!!.groupValues[1].toLong() * block
                val count = Regex("count=(\\d+)").find(command)!!.groupValues[1].toInt() * block
                val data = files.getValue(remote)
                val bytes = if (transientChunkFailures-- > 0 || (failChunkAt != null && offset >= failChunkAt!!)) byteArrayOf()
                    else data.copyOfRange(offset.toInt(), minOf(data.size, offset.toInt() + count))
                Files.write(request.outputFile!!, Base64.getMimeEncoder().encode(bytes))
                CommandResult(0, "")
            }
            else -> error("Unexpected command: ${request.args}")
        }
    }
}

internal fun apkBytes(seed: Int = 0, payloadSize: Int = 256): ByteArray = ByteArrayOutputStream().also { bytes ->
    ZipOutputStream(bytes).use { zip ->
        zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
        zip.write("manifest-$seed".toByteArray())
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("classes.dex"))
        zip.write(Random(seed).nextBytes(payloadSize))
        zip.closeEntry()
    }
}.toByteArray()

class AdbClientTest {
    private val root = Files.createTempDirectory("hookstudio-test-")
    @After fun cleanup() = deleteTree(root)

    @Test fun `parse daemon startup messages and Windows line endings`() {
        val devices = parseAdbDevices("* daemon started successfully\r\nList of devices attached\r\nphone\tdevice model:Test\r\nlocked\tunauthorized\r\noffline\toffline\r\n")
        assertEquals(listOf("device", "unauthorized", "offline"), devices.map { it.state })
    }

    @Test fun `reject missing unauthorized offline and ambiguous devices`() {
        val fake = FakeAdb()
        listOf("", "phone\tunauthorized", "phone\toffline", "phone\tdevice\nother\tdevice").forEach { state ->
            fake.devices = "List of devices attached\n$state\n"
            assertFailsWith<IllegalStateException> { AdbClient(fake, preferredSerial = null).connect() }
        }
    }

    @Test fun `respect selected device and bind all subsequent commands`() {
        val fake = FakeAdb().apply { devices += "other\tdevice\n" }
        val device = AdbClient(fake, preferredSerial = "phone").connect()
        assertEquals("phone", device.serial)
        assertEquals(fake.paths, device.apkPaths("com.example.app"))
    }

    @Test fun `do not treat diagnostics as package paths and choose base before split`() {
        val fake = FakeAdb().apply {
            paths = listOf("/data/app/test/split_config.en.apk", "/data/app/test/base.apk", "/data/app/test/base.apk")
        }
        assertEquals(listOf("/data/app/test/base.apk", "/data/app/test/split_config.en.apk"), AdbDevice("phone", fake).apkPaths("com.example.app"))
        fake.paths = emptyList()
        assertFailsWith<IllegalStateException> { AdbDevice("phone", fake).apkPaths("com.example.app") }
    }

    @Test fun `retain valid single monolithic APK with nonstandard filename`() {
        val fake = FakeAdb().apply { paths = listOf("/system/app/Example/Example.apk") }
        assertEquals(fake.paths, AdbDevice("phone", fake).apkPaths("com.example.app"))
    }

    @Test fun `normal download validates bytes and manifest`() {
        val fake = FakeAdb()
        val destination = root.resolve("base.apk")
        AdbDevice("phone", fake).pullApk(fake.paths.first(), destination)
        assertContentEquals(fake.files.getValue(fake.paths.first()), Files.readAllBytes(destination))
        assertEquals(0, fake.chunkCalls)
        assertEquals(listOf("base.apk"), Files.list(root).use { it.map { p -> p.fileName.toString() }.toList() })
    }

    @Test fun `0 percent failure falls back to encoded blocks and verifies exact content`() {
        val fake = FakeAdb().apply {
            files[paths.first()] = apkBytes(payloadSize = 180_000)
            failPull = true
        }
        val destination = root.resolve("base.apk")
        AdbDevice("phone", fake, initialChunkSize = 64 * 1024).pullApk(fake.paths.first(), destination)
        assertContentEquals(fake.files.getValue(fake.paths.first()), Files.readAllBytes(destination))
        assertTrue(fake.chunkCalls > 2)
        assertTrue(fake.requests.any { it.args.contains("-Z") })
    }

    @Test fun `successful exit with truncated file is never accepted`() {
        val fake = FakeAdb().apply { truncatedSuccess = true }
        val destination = root.resolve("base.apk")
        AdbDevice("phone", fake).pullApk(fake.paths.first(), destination)
        assertContentEquals(fake.files.getValue(fake.paths.first()), Files.readAllBytes(destination))
        assertTrue(fake.chunkCalls > 0)
    }

    @Test fun `retry corrupted block without duplicate or missing bytes`() {
        val fake = FakeAdb().apply {
            files[paths.first()] = apkBytes(payloadSize = 180_000)
            failPull = true
            transientChunkFailures = 2
        }
        val destination = root.resolve("base.apk")
        AdbDevice("phone", fake, initialChunkSize = 256 * 1024).pullApk(fake.paths.first(), destination)
        assertContentEquals(fake.files.getValue(fake.paths.first()), Files.readAllBytes(destination))
    }

    @Test fun `permanent failure preserves old APK and removes all partial files`() {
        val fake = FakeAdb().apply { deniedPath = paths.first() }
        val destination = Files.write(root.resolve("base.apk"), apkBytes(seed = 5))
        val old = Files.readAllBytes(destination)
        val error = assertFailsWith<IllegalStateException> { AdbDevice("phone", fake).pullApk(fake.paths.first(), destination) }
        assertContains(error.message.orEmpty(), "Permission denied")
        assertContentEquals(old, Files.readAllBytes(destination))
        assertEquals(0, fake.chunkCalls)
        assertEquals(1L, Files.list(root).use { it.count() })
    }

    @Test fun `bounded retries preserve original after repeated disconnections`() {
        val fake = FakeAdb().apply { failPull = true; failChunkAt = 0 }
        val destination = Files.write(root.resolve("base.apk"), apkBytes(seed = 7))
        val old = Files.readAllBytes(destination)
        val error = assertFailsWith<IllegalStateException> { AdbDevice("phone", fake).pullApk(fake.paths.first(), destination) }
        assertContains(error.message.orEmpty(), "退出码 1")
        assertContains(error.message.orEmpty(), "请检查 USB")
        assertEquals(6, fake.chunkCalls)
        assertContentEquals(old, Files.readAllBytes(destination))
        assertEquals(1L, Files.list(root).use { it.count() })
    }

    @Test fun `invalid zip and missing manifest are rejected`() {
        val empty = Files.write(root.resolve("empty.apk"), byteArrayOf())
        assertNotNull(validationError(empty))
        val text = Files.writeString(root.resolve("text.apk"), "not an apk")
        assertNotNull(validationError(text))
        val zip = root.resolve("plain.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { it.putNextEntry(ZipEntry("readme")); it.write(1); it.closeEntry() }
        assertContains(validationError(zip).orEmpty(), "AndroidManifest.xml")
        assertNotNull(validationError(root.resolve("missing.apk")))
    }

    @Test fun `matching byte size does not make a corrupt APK valid`() {
        val fake = FakeAdb().apply { files[paths.first()] = "not-an-apk".toByteArray() }
        val destination = Files.write(root.resolve("base.apk"), apkBytes(seed = 9))
        val old = Files.readAllBytes(destination)
        assertFailsWith<IllegalStateException> { AdbDevice("phone", fake).pullApk(fake.paths.first(), destination) }
        assertContentEquals(old, Files.readAllBytes(destination))
        assertEquals(1L, Files.list(root).use { it.count() })
    }

    @Test fun `package name cannot escape project directory or inject shell commands`() {
        listOf("", ".", "..", "../../other", "com.test;id", "com.a\nb", "com..test", "com.a-b").forEach {
            assertFailsWith<IllegalArgumentException> { requirePackageName(it) }
        }
        listOf("com.tencent.wework", "android", "com.example._private").forEach { assertEquals(it, requirePackageName(it)) }
    }
}
