package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path

/** Replaces the APK set only after every base/split APK has passed validation. */
internal class ApkRepository(private val device: AdbDevice, private val log: (String) -> Unit = {}) {
    fun download(packageName: String, projectRoot: Path): List<Path> {
        val remotePaths = device.apkPaths(packageName)
        Files.createDirectories(projectRoot)
        val stage = Files.createTempDirectory(projectRoot, ".apk-download-")
        val destination = projectRoot.resolve("apk")
        try {
            remotePaths.forEachIndexed { index, remote ->
                val localName = if (index == 0) "base.apk" else "split-$index.apk"
                log("正在读取 APK：${index + 1}/${remotePaths.size}（${remote.substringAfterLast('/')}）")
                device.pullApk(remote, stage.resolve(localName))
            }
            check(device.apkPaths(packageName) == remotePaths) { "下载期间应用已更新，请重新读取 $packageName" }
            publishDirectory(stage, destination, log)
            return remotePaths.indices.map { destination.resolve(if (it == 0) "base.apk" else "split-$it.apk") }
        } finally {
            cleanup(stage)
        }
    }

    private fun cleanup(directory: Path) {
        try { deleteTree(directory) }
        catch (error: Exception) { log("临时目录清理失败：$directory（${error.message}）") }
    }
}

internal fun deleteTree(directory: Path) {
    if (!Files.exists(directory)) return
    Files.walk(directory).use { files -> files.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
}
