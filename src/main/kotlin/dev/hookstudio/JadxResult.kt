package dev.hookstudio

import java.nio.file.Files
import java.nio.file.Path

/** JADX 1.5+ uses exit code 3 when processing finished but individual methods failed. */
internal fun checkJadxResult(stage: Path, result: CommandResult): Int {
    val errors = Regex("finished with errors, count:\\s*(\\d+)", RegexOption.IGNORE_CASE)
        .findAll(result.output).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() ?: 0
    check(result.exitCode == 0 || (result.exitCode == 3 && errors > 0)) {
        result.failure("JADX 反编译失败，已保留上次结果")
    }
    val hasOutput = listOf("sources", "resources").any { name ->
        val directory = stage.resolve(name)
        Files.isDirectory(directory) && Files.walk(directory).use { paths -> paths.anyMatch(Files::isRegularFile) }
    }
    check(hasOutput) { "JADX 未生成源码或资源文件，已保留上次结果" }
    return errors
}
