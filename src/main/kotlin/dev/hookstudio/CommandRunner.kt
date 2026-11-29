package dev.hookstudio

import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal data class CommandResult(val exitCode: Int, val output: String) {
    fun failure(action: String): String = "$action（退出码 $exitCode）" +
        output.takeIf { it.isNotBlank() }?.let { "：\n$it" }.orEmpty()
}

internal data class CommandRequest(
    val args: List<String>,
    val timeoutSeconds: Long = 60,
    val outputFile: Path? = null,
    val environment: Map<String, String> = emptyMap(),
    val onOutputLine: ((String) -> Unit)? = null
)

internal fun interface CommandRunner {
    fun execute(request: CommandRequest): CommandResult
}

/** Captures diagnostics only; binary stdout goes directly to a file. */
internal object Shell : CommandRunner {
    fun run(vararg args: String, timeoutSeconds: Long = 60): CommandResult =
        execute(CommandRequest(args.toList(), timeoutSeconds))

    override fun execute(request: CommandRequest): CommandResult {
        require(request.args.isNotEmpty()) { "命令不能为空" }
        require(request.timeoutSeconds > 0) { "命令超时必须大于 0" }
        val normalizedArgs = request.args.toMutableList().apply { this[0] = normalizeTool(this[0]) }
        val executable = normalizedArgs.first()
        val processEnvironment = request.environment.toMutableMap()
        val processArgs = if (isWindows() &&
            (executable.endsWith(".bat", true) || executable.endsWith(".cmd", true))) {
            // Expand argument values only once, with delayed expansion disabled. This keeps
            // literal %NAME%, ! and & in Windows paths from becoming cmd instructions.
            normalizedArgs.forEachIndexed { index, value ->
                require(value.none { it == '"' || it == '\r' || it == '\n' || it == '\u0000' }) {
                    "Windows 批处理参数不能包含引号、换行或空字符"
                }
                processEnvironment["HOOKSTUDIO_BATCH_ARG_$index"] = value
            }
            val command = normalizedArgs.indices.joinToString(" ") { "\"%HOOKSTUDIO_BATCH_ARG_$it%\"" }
            listOf("cmd.exe", "/d", "/v:off", "/s", "/c", "\"$command\"")
        } else normalizedArgs
        val process = try {
            ProcessBuilder(processArgs).apply {
                environment().putAll(processEnvironment)
                if (request.outputFile == null) {
                    redirectErrorStream(true)
                } else {
                    redirectOutput(request.outputFile.toFile())
                }
            }.start()
        } catch (error: IOException) {
            val tool = request.args.first()
            val hint = when (tool.lowercase()) {
                "adb" -> "请检查 Android Platform Tools 和本地目录写入权限"
                "jadx" -> "请检查 JADX 是否已安装，以及本地目录写入权限"
                else -> "请检查程序路径和本地目录写入权限"
            }
            return CommandResult(127, "无法执行 $tool：$hint（${error.message.orEmpty()}）")
        }
        process.outputStream.close()
        val output = DiagnosticBuffer()
        val readError = AtomicReference<Exception?>()
        val stream = if (request.outputFile == null) process.inputStream else process.errorStream
        val reader = thread(isDaemon = true, name = "hookstudio-command-output") {
            try {
                stream.bufferedReader(Charsets.UTF_8).use { input ->
                    val buffer = CharArray(4096)
                    val line = StringBuilder()
                    fun emitLine() {
                        if (line.isNotEmpty()) {
                            request.onOutputLine?.invoke(line.toString())
                            line.setLength(0)
                        }
                    }
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.append(buffer, count)
                        if (request.onOutputLine != null) {
                            for (index in 0 until count) {
                                val char = buffer[index]
                                if (char == '\n' || char == '\r') emitLine()
                                else {
                                    line.append(char)
                                    if (line.length >= 8192) emitLine()
                                }
                            }
                        }
                    }
                    emitLine()
                }
            } catch (error: Exception) {
                readError.set(error)
                terminate(process)
            }
        }
        try {
            if (!process.waitFor(request.timeoutSeconds, TimeUnit.SECONDS)) {
                terminate(process)
                reader.join(2_000)
                return CommandResult(124, "命令超时（${request.timeoutSeconds} 秒）：${request.args.joinToString(" ")}\n${output.text()}".trim())
            }
            reader.join(2_000)
            if (reader.isAlive) {
                stream.close()
                reader.join(1_000)
                return CommandResult(125, "命令输出未完整结束：${request.args.joinToString(" ")}\n${output.text()}".trim())
            }
            readError.get()?.let { error ->
                return CommandResult(125, "读取命令输出失败：${error.message}\n${output.text()}".trim())
            }
            return CommandResult(process.exitValue(), output.text())
        } catch (error: InterruptedException) {
            terminate(process)
            Thread.currentThread().interrupt()
            throw error
        } finally {
            if (process.isAlive) terminate(process)
            stream.close()
        }
    }

    private fun terminate(process: Process) {
        process.descendants().use { children -> children.forEach { it.destroyForcibly() } }
        process.destroyForcibly()
        process.waitFor(2, TimeUnit.SECONDS)
    }
}

private class DiagnosticBuffer(private val limit: Int = 256 * 1024) {
    private val value = StringBuilder()
    private var truncated = false

    @Synchronized
    fun append(chars: CharArray, count: Int) {
        value.append(chars, 0, count)
        if (value.length > limit) {
            value.delete(0, value.length - limit)
            truncated = true
        }
    }

    @Synchronized
    fun text(): String = (if (truncated) "[较早输出已省略]\n" else "") +
        value.toString().replace('\r', '\n').trim()
}
