package dev.hookstudio

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

internal fun requirePackageName(value: String): String {
    require(value.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*"))) {
        "包名格式不正确：$value"
    }
    return value
}

internal data class AdbDeviceInfo(val serial: String, val state: String, val details: String)

internal fun parseAdbDevices(output: String): List<AdbDeviceInfo> = output.lineSequence().mapNotNull { line ->
    Regex("^(\\S+)\\s+(device|offline|unauthorized|recovery|sideload|bootloader|no permissions)(?:\\s+(.*))?$")
        .matchEntire(line.trim())?.let { AdbDeviceInfo(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
}.toList()

internal class AdbClient(
    private val runner: CommandRunner = Shell,
    private val log: (String) -> Unit = {},
    private val preferredSerial: String? = System.getenv("ANDROID_SERIAL")
) {
    fun connect(): AdbDevice {
        val result = runner.execute(CommandRequest(listOf("adb", "devices", "-l"), 20))
        check(result.exitCode == 0) { result.failure("无法检测 ADB 设备") }
        val devices = parseAdbDevices(result.output)
        val requested = preferredSerial?.takeIf { it.isNotBlank() }
        val selected = if (requested != null) {
            devices.singleOrNull { it.serial == requested } ?: error("找不到 ANDROID_SERIAL 指定的设备：$requested")
        } else {
            val ready = devices.filter { it.state == "device" }
            check(ready.size <= 1) { "检测到多个设备：${ready.joinToString { it.serial }}；请设置 ANDROID_SERIAL 指定目标设备" }
            ready.singleOrNull() ?: devices.singleOrNull()
                ?: error("没有可用设备，请连接手机、开启 USB 调试并确认授权")
        }
        check(selected.state == "device") {
            when (selected.state) {
                "unauthorized" -> "设备 ${selected.serial} 未授权，请在手机上确认 USB 调试授权"
                "offline" -> "设备 ${selected.serial} 离线，请重新连接 USB 并确认调试状态"
                else -> "设备 ${selected.serial} 不可用：${selected.state} ${selected.details}"
            }
        }
        return AdbDevice(selected.serial, runner, log)
    }
}

/** All commands in one operation stay bound to the same physical device. */
internal class AdbDevice(
    val serial: String,
    private val runner: CommandRunner,
    private val log: (String) -> Unit = {},
    private val initialChunkSize: Int = 4 * 1024 * 1024
) {
    fun run(vararg args: String, timeoutSeconds: Long = 60, outputFile: Path? = null): CommandResult =
        runner.execute(CommandRequest(listOf("adb", "-s", serial) + args, timeoutSeconds, outputFile))

    fun apkPaths(packageName: String): List<String> {
        requirePackageName(packageName)
        val result = run("shell", "pm", "path", packageName, timeoutSeconds = 20)
        check(result.exitCode == 0) { result.failure("无法读取 $packageName 的 APK 路径") }
        val paths = result.output.lineSequence().map(String::trim).filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }.distinct().toList()
        check(paths.isNotEmpty()) { "设备 $serial 上找不到包：$packageName" }
        check(paths.all { it.startsWith('/') && it.endsWith(".apk") && it.none { ch -> ch == '\n' || ch == '\r' || ch == '\u0000' } }) {
            "设备返回了无效的 APK 路径：$packageName"
        }
        val base = paths.singleOrNull { it.substringAfterLast('/') == "base.apk" }
            ?: paths.singleOrNull()
            ?: error("设备没有返回唯一的 base.apk：$packageName")
        return listOf(base) + paths.filter { it != base }.sorted()
    }

    fun pullApk(remote: String, destination: Path, timeoutSeconds: Long = 180) {
        val parent = destination.toAbsolutePath().parent
        Files.createDirectories(parent)
        val partial = Files.createTempFile(parent, ".apk-", ".part")
        try {
            val sizeResult = run("shell", "stat", "-c", "%s", shellQuote(remote), timeoutSeconds = 20)
            val expectedSize = sizeResult.output.trim().toLongOrNull()
            check(sizeResult.exitCode == 0 && expectedSize != null && expectedSize > 0) {
                sizeResult.failure("无法确认远端 APK 大小：$remote")
            }
            val errors = mutableListOf<String>()
            repeat(2) { attempt ->
                if (attempt > 0) {
                    log("APK 传输中断，等待设备 $serial 重连后关闭压缩重试")
                    waitForDevice()
                }
                Files.deleteIfExists(partial)
                val args = if (attempt == 0) arrayOf("pull", remote, partial.toString())
                    else arrayOf("pull", "-Z", remote, partial.toString())
                val result = run(*args, timeoutSeconds = timeoutSeconds)
                val invalid = if (result.exitCode == 0) validationError(partial, expectedSize) else result.failure("adb pull 失败")
                if (invalid == null) {
                    Files.move(partial, destination, StandardCopyOption.REPLACE_EXISTING)
                    return
                }
                errors += invalid
                if (isPermanentFailure(result.output)) error("读取 APK 失败：$remote\n$invalid")
                log("APK 读取未完成：$invalid")
            }
            log("常规 ADB 传输失败，改用分块读取（可自动缩小分块并重试）：$remote")
            try {
                pullInChunks(remote, partial, expectedSize)
                validationError(partial, expectedSize)?.let { error(it) }
            } catch (error: Exception) {
                if (error is InterruptedException) throw error
                throw IllegalStateException(
                    "读取 APK 失败：$remote\n${errors.joinToString("\n")}\n分块读取：${error.message}\n" +
                        "设备：$serial。请检查 USB 线、接口和调试授权；文件尚未替换，可重新读取。", error
                )
            }
            Files.move(partial, destination, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(partial) }.onFailure { log("临时 APK 清理失败：$partial（${it.message}）") }
        }
    }

    private fun pullInChunks(remote: String, partial: Path, expectedSize: Long) {
        val blockSize = 16 * 1024
        require(initialChunkSize >= blockSize && initialChunkSize % blockSize == 0)
        var chunkSize = initialChunkSize
        var offset = 0L
        var nextProgress = 10
        var failures = 0
        var consecutiveSuccesses = 0
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10)
        val chunk = Files.createTempFile(partial.parent, ".apk-chunk-", ".part")
        try {
            waitForDevice()
            Files.newOutputStream(partial).use { output ->
                while (offset < expectedSize) {
                    check(System.nanoTime() < deadline) { "分块传输超过 10 分钟，请检查 USB 连接后重试" }
                    var completed = false
                    repeat(6) { attempt ->
                        if (completed) return@repeat
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("APK 读取已中断")
                        val count = minOf(chunkSize.toLong(), expectedSize - offset)
                        val command = "dd if=${shellQuote(remote)} bs=$blockSize skip=${offset / blockSize} " +
                            "count=${(count + blockSize - 1) / blockSize} 2>/dev/null | base64"
                        val result = run("exec-out", command, timeoutSeconds = 30, outputFile = chunk)
                        // Encoding avoids unstable USB binary transfers; never decode the whole APK in memory.
                        val decoded = if (result.exitCode == 0 && Files.isRegularFile(chunk)) runCatching {
                            Files.newInputStream(chunk).buffered(64 * 1024).use { input ->
                                Base64.getMimeDecoder().wrap(input).use { it.readNBytes(count.toInt() + 1) }
                            }
                        }.getOrNull() else null
                        if (decoded != null && decoded.size.toLong() == count) {
                            output.write(decoded)
                            offset += count
                            completed = true
                            consecutiveSuccesses++
                            if (consecutiveSuccesses >= 8 && chunkSize < initialChunkSize) {
                                chunkSize = minOf(initialChunkSize, chunkSize * 4)
                                consecutiveSuccesses = 0
                            }
                        } else {
                            failures++
                            consecutiveSuccesses = 0
                            check(attempt < 5 && failures < 32) {
                                result.failure("分块 $offset 读取失败，预期 $count 字节，实际 ${decoded?.size ?: 0} 字节；累计失败 $failures 次")
                            }
                            if (attempt >= 2) chunkSize = maxOf(blockSize, chunkSize / 4)
                            log("分块传输中断，等待重连并重试（偏移 $offset，分块 ${chunkSize / 1024} KiB）")
                            waitForDevice()
                        }
                    }
                    val progress = (offset * 100 / expectedSize).toInt()
                    if (progress >= nextProgress || offset == expectedSize) {
                        log("APK 分块读取：$progress%（$offset / $expectedSize 字节）")
                        nextProgress = (progress / 10 + 1) * 10
                    }
                }
            }
        } finally {
            runCatching { Files.deleteIfExists(chunk) }.onFailure { log("临时分块清理失败：$chunk（${it.message}）") }
        }
    }

    private fun waitForDevice() {
        val result = run("wait-for-device", timeoutSeconds = 15)
        check(result.exitCode == 0) { result.failure("等待设备 $serial 重连失败，请检查 USB 连接和调试授权") }
    }
}

private fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

private fun isPermanentFailure(output: String): Boolean = listOf(
    "permission denied", "no such file", "remote object", "unauthorized", "insufficient space", "no space left"
).any { output.contains(it, ignoreCase = true) }

internal fun validationError(apk: Path, expectedSize: Long? = null): String? {
    if (!Files.isRegularFile(apk)) return "ADB 没有生成 APK 文件"
    val actualSize = Files.size(apk)
    if (expectedSize != null && actualSize != expectedSize) return "APK 大小不符：预期 $expectedSize 字节，实际 $actualSize 字节"
    if (actualSize == 0L) return "APK 文件为空"
    return try {
        ZipFile(apk.toFile()).use { zip ->
            val manifest = zip.getEntry("AndroidManifest.xml")
            if (manifest == null || manifest.isDirectory || manifest.size == 0L) "APK 缺少有效的 AndroidManifest.xml"
            else { zip.getInputStream(manifest).use { it.transferTo(OutputStream.nullOutputStream()) }; null }
        }
    } catch (error: Exception) {
        "APK 文件损坏或未下载完整：${error.message}"
    }
}
