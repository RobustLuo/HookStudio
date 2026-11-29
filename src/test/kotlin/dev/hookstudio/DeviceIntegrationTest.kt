package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt in with HOOKSTUDIO_DEVICE_TEST_PACKAGE; never needs a device in normal builds. */
class DeviceIntegrationTest {
    @Test fun `download installed app through production client and compare device SHA256`() {
        val pkg = System.getenv("HOOKSTUDIO_DEVICE_TEST_PACKAGE")
        assumeTrue("Set HOOKSTUDIO_DEVICE_TEST_PACKAGE to opt in", !pkg.isNullOrBlank())
        val forceFallback = System.getenv("HOOKSTUDIO_DEVICE_TEST_FORCE_FALLBACK") == "1"
        val runner = CommandRunner { request ->
            if (forceFallback && request.args.drop(3).firstOrNull() == "pull") {
                println("Fault injection: simulate interrupted adb pull; fallback commands still use the real device")
                CommandResult(1, "[  0%] ${request.args[request.args.lastIndex - 1]}")
            } else Shell.execute(request)
        }
        val device = AdbClient(runner, ::println).connect()
        val root = Path.of("build", "device-smoke", requirePackageName(pkg!!)).toAbsolutePath()
        val downloaded = ApkRepository(device, ::println).download(pkg, root)
        assertTrue(downloaded.isNotEmpty())
        val remotePaths = device.apkPaths(pkg)
        downloaded.forEachIndexed { index, apk ->
            assertNull(validationError(apk))
            val remote = device.run("shell", "sha256sum", "'${remotePaths[index].replace("'", "'\"'\"'")}'", timeoutSeconds = 60)
            assertEquals(0, remote.exitCode, remote.output)
            val expected = remote.output.trim().substringBefore(' ')
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(apk).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            assertEquals(expected, actual, "Device and local APK differ")
            println("Verified APK: $apk (${Files.size(apk)} bytes), SHA256=$actual")
        }
    }
}
