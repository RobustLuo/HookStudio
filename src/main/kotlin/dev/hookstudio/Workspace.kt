package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** Fingerprint the actual APK bytes so old sources cannot be exported for a newly read app. */
internal fun apkSetRevision(directory: Path): String {
    val apks = Files.list(directory).use { files ->
        files.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".apk", true) }
            .sorted().toList()
    }
    check(apks.isNotEmpty()) { "没有可用 APK，请先读取当前应用" }
    val digest = MessageDigest.getInstance("SHA-256")
    apks.forEach { apk ->
        digest.update(apk.fileName.toString().toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
        Files.newInputStream(apk).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Publish generated files as a set, restoring the previous directory if the move fails. */
internal fun publishDirectory(stage: Path, destination: Path, log: (String) -> Unit = {}) {
    var backup: Path? = null
    if (Files.exists(destination)) {
        backup = Files.createTempDirectory(destination.parent, ".${destination.fileName}-backup-")
        Files.delete(backup)
        Files.move(destination, backup)
    }
    try {
        Files.move(stage, destination)
    } catch (error: Exception) {
        backup?.let {
            try { Files.move(it, destination) }
            catch (restoreError: Exception) {
                error.addSuppressed(restoreError)
                log("原目录保留在 $it，恢复失败：${restoreError.message}")
            }
        }
        throw error
    }
    backup?.let { directory ->
        runCatching { deleteTree(directory) }.onFailure { log("旧目录清理失败：$directory（${it.message}）") }
    }
}
