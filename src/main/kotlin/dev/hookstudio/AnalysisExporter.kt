package dev.hookstudio

import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal fun exportFileName(value: String, defaultName: String): String {
    val name = value.trim().replace(Regex("(?i)\\.(zip|txt)$"), "").ifBlank { defaultName }
    require(name.isNotBlank() && name != "." && name != "..") { "请填写导出文件名" }
    require(!name.contains(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")) && !name.endsWith('.') && !name.endsWith(' ')) {
        "文件名不能包含路径或 \\ / : * ? \" < > |，末尾不能是空格或句点"
    }
    require(!name.substringBefore('.').matches(Regex("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"))) { "请换一个文件名：$name 是系统保留名称" }
    require(name.toByteArray(Charsets.UTF_8).size <= 180) { "文件名过长，请缩短至 180 字节以内（约 60 个汉字）" }
    return name
}

internal data class AnalysisExportRequest(
    val projectRoot: Path,
    val outputDirectory: Path,
    val packageName: String,
    val appNames: AppNames,
    val fileName: String = "",
    val apkRevision: String
)

internal data class AnalysisExportResult(
    val directory: Path, val archive: Path,
    val fileCount: Int, val sourceCount: Int, val resourceCount: Int
)

/** Streams every original file into a verified ZIP without producing a merged text copy. */
internal class AnalysisExporter(private val log: (String) -> Unit = {}) {
    private data class Input(val path: Path, val name: String, val size: Long, val modified: FileTime)
    private data class Snapshot(val files: List<Input>, val directories: List<String>)

    fun export(request: AnalysisExportRequest, now: LocalDateTime = LocalDateTime.now()): AnalysisExportResult {
        val buffer = ByteArray(64 * 1024)
        val root = request.projectRoot.toRealPath()
        requirePackageName(request.packageName)
        val timestamp = now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val automatic = safeDefaultName(request.appNames.bestLabel(request.packageName), request.packageName) + "-" + timestamp
        val name = exportFileName(request.fileName, automatic)
        val output = request.outputDirectory.toAbsolutePath().normalize()
        require(!output.startsWith(root)) { "导出位置不能位于当前项目内部" }
        Files.createDirectories(output)
        require(!output.toRealPath().startsWith(root)) { "导出位置不能位于当前项目内部" }
        check(apkSetRevision(root.resolve("apk")) == request.apkRevision) { "APK 已变化，请重新反编译后再导出" }
        check(Files.readString(root.resolve("decompiled/.apk-revision")).trim() == request.apkRevision) { "反编译结果与当前 APK 不一致，请重新反编译" }
        check(Files.isDirectory(root.resolve("decompiled/sources")) || Files.isDirectory(root.resolve("decompiled/resources"))) { "缺少反编译结果，请先执行 JADX 反编译" }
        val mode = root.resolve("decompiled/.jadx-mode").takeIf(Files::isRegularFile)?.let(Files::readString)?.trim() ?: "auto"
        val modeNote = when (mode) {
            "simple" -> "快速模式：保留类、方法签名和简化指令，忽略调试变量名，可能包含 goto；需要重建控制流时，可在软件中单独执行 JADX 反编译。"
            "fallback" -> "指令模式：保留类、方法签名与原始指令，忽略调试变量名，包含寄存器和跳转，不是可编译的 Java 源码；需要重建控制流时，可在软件中单独执行 JADX 反编译。"
            else -> "常规模式：尝试重建控制流；反编译结果仍需结合原始 APK 核对。"
        }
        log("反编译模式：$modeNote")
        val warning = root.resolve("decompiled/.jadx-incomplete").takeIf(Files::isRegularFile)?.let(Files::readString)?.trim()
        if (warning != null) log("注意：$warning")
        val snapshot = snapshot(root)
        check(snapshot.files.isNotEmpty()) { "没有可导出的文件" }
        var metadata = "_HookStudio"
        var suffix = 2
        val topLevel = (snapshot.files.map { it.name.substringBefore('/') } + snapshot.directories.map { it.substringBefore('/') }).toSet()
        while (metadata in topLevel) metadata = "_HookStudio-${suffix++}"
        val sourceCount = snapshot.files.count { it.name.startsWith("decompiled/sources/") }
        val resourceCount = snapshot.files.count { it.name.startsWith("decompiled/resources/") }
        val stage = Files.createTempDirectory(output, ".export-")
        try {
            val archive = stage.resolve("$name.zip")
            val infoDir = Files.createDirectory(stage.resolve("metadata"))
            val index = infoDir.resolve("file-index.tsv")
            var lastLog = System.nanoTime()
            log("开始整合 ${snapshot.files.size} 个文件：源码 $sourceCount 个，资源 $resourceCount 个；全部原件保留在 ZIP 中")
            ZipOutputStream(Files.newOutputStream(archive).buffered(256 * 1024), Charsets.UTF_8).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                snapshot.directories.forEach { directory -> zip.putNextEntry(ZipEntry("$directory/")); zip.closeEntry() }
                Files.newBufferedWriter(index, Charsets.UTF_8).use { listing ->
                    listing.appendLine("path\tbytes\tsha256")
                    snapshot.files.forEachIndexed { indexNumber, input ->
                        val hash = addOriginal(zip, input, buffer)
                        checkUnchanged(input)
                        listing.append(input.name).append('\t').append(input.size.toString()).append('\t').appendLine(hash)
                        if (System.nanoTime() - lastLog >= 1_000_000_000L || indexNumber == snapshot.files.lastIndex) {
                            log("正在整合：${indexNumber + 1}/${snapshot.files.size} 个文件，全部原件保留在 ZIP 中")
                            lastLog = System.nanoTime()
                        }
                    }
                }
                val info = infoDir.resolve("analysis-info.json")
                Files.writeString(info, """
                    {
                      "appName": "${jsonEscape(request.appNames.bestLabel(request.packageName))}",
                      "package": "${jsonEscape(request.packageName)}",
                      "generatedAt": "$timestamp",
                      "apkRevision": "${jsonEscape(request.apkRevision)}",
                      "fileCount": ${snapshot.files.size},
                      "sourceFileCount": $sourceCount,
                      "resourceFileCount": $resourceCount,
                      "containsAllProjectFiles": true,
                      "decompilationComplete": ${warning == null},
                      "decompilationMode": "${jsonEscape(mode)}",
                      "decompilationWarning": "${jsonEscape(warning.orEmpty())}",
                      "exportFormat": "zip"
                    }
                """.trimIndent() + "\n")
                val prompt = infoDir.resolve("AI_PROMPT.md")
                Files.writeString(prompt, """
                    # APK 完整分析包

                    应用：`${request.appNames.bestLabel(request.packageName)}`
                    包名：`${request.packageName}`

                    - `decompiled/sources/`：全部反编译源码结果。
                    - `decompiled/resources/`：全部反编译资源结果。
                    - `apk/`：所有原始 APK，包含已读取的 Split APK。
                    - 项目中的其他原始文件也按原路径保留。
                    - `$metadata/file-index.tsv`：每个原始文件的路径、字节数和 SHA-256。
                    - `$metadata/analysis-info.json`：目标 APK 内容指纹与导出统计。

                    反编译模式：$modeNote

                    ${warning?.let { "**注意：$it**" } ?: "JADX 未报告处理错误，但反编译结果仍需结合原始 APK 核对。"}

                    请先定位与目标功能有关的文件，再分析调用流程、类名、方法名、参数和返回值。
                    若要编写 LSPosed/Xposed 模块，请先说明候选 Hook 点，再给出独立模块代码。
                    反编译不等于原始源码；遇到 JADX 错误注释或缺失逻辑时，请结合原始 APK 核对，明确说明不确定性。
                """.trimIndent() + "\n")
                listOf(index, info, prompt).forEach { path ->
                    zip.putNextEntry(ZipEntry("$metadata/${path.fileName}"))
                    Files.newInputStream(path).use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            zip.write(buffer, 0, count)
                        }
                    }
                    zip.closeEntry()
                }
            }
            log("正在校验整合包：逐项检查文件数量、大小和 CRC…")
            verifyArchive(archive, snapshot.files.size + snapshot.directories.size + 3, buffer)
            check(snapshot == snapshot(root)) { "导出期间项目文件发生变化，未发布本次结果，请重试" }
            check(apkSetRevision(root.resolve("apk")) == request.apkRevision) { "导出期间 APK 发生变化，未发布本次结果，请重新读取并反编译" }
            deleteTree(infoDir)
            val destination = publishNew(stage, output, name)
            return AnalysisExportResult(destination, destination.resolve("$name.zip"), snapshot.files.size, sourceCount, resourceCount)
        } finally {
            runCatching { deleteTree(stage) }.onFailure { log("导出临时目录清理失败：${it.message}") }
        }
    }

    private fun snapshot(root: Path): Snapshot {
        val files = mutableListOf<Input>()
        val directories = mutableListOf<String>()
        fun name(path: Path): String {
            val parts = root.relativize(path).map(Path::toString)
            check(parts.none { it.contains('\\') || it == ".." || it == "." }) { "文件名无法安全打包：$path" }
            return parts.joinToString("/")
        }
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (dir != root) directories += name(dir)
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                check(attrs.isRegularFile && !attrs.isSymbolicLink) { "项目含有符号链接或特殊文件，无法完整打包：$file" }
                files += Input(file, name(file), attrs.size(), attrs.lastModifiedTime())
                return FileVisitResult.CONTINUE
            }
        })
        return Snapshot(files.sortedBy(Input::name), directories.sorted())
    }

    private fun checkUnchanged(input: Input) {
        val current = Files.readAttributes(input.path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        check(current.isRegularFile && current.size() == input.size && current.lastModifiedTime() == input.modified) {
            "导出期间文件发生变化，未发布本次结果：${input.name}"
        }
    }

    private fun addOriginal(zip: ZipOutputStream, input: Input, buffer: ByteArray): String {
        checkUnchanged(input)
        val digest = MessageDigest.getInstance("SHA-256")
        zip.putNextEntry(ZipEntry(input.name).apply { lastModifiedTime = input.modified })
        var copied = 0L
        Files.newInputStream(input.path).use { stream ->
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                zip.write(buffer, 0, count)
                digest.update(buffer, 0, count)
                copied += count
            }
        }
        zip.closeEntry()
        check(copied == input.size) { "文件未完整读取：${input.name}" }
        val hash = digest.digest()
        val digits = "0123456789abcdef"
        return CharArray(hash.size * 2).also { chars ->
            hash.forEachIndexed { index, byte ->
                val value = byte.toInt() and 0xff
                chars[index * 2] = digits[value ushr 4]
                chars[index * 2 + 1] = digits[value and 15]
            }
        }.concatToString()
    }

    private fun verifyArchive(archive: Path, expectedEntries: Int, buffer: ByteArray) {
        ZipFile(archive.toFile(), Charsets.UTF_8).use { zip ->
            check(zip.size() == expectedEntries) { "整合包文件数量校验失败" }
            val entries = zip.entries()
            var checked = 0
            var lastLog = System.nanoTime()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                var size = 0L
                val crc = CRC32()
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        crc.update(buffer, 0, count)
                    }
                }
                check(size == entry.size && crc.value == entry.crc) { "整合包校验失败：${entry.name}" }
                checked++
                if (System.nanoTime() - lastLog >= 1_000_000_000L) {
                    log("正在校验：$checked/$expectedEntries 项")
                    lastLog = System.nanoTime()
                }
            }
        }
    }

    private fun publishNew(stage: Path, output: Path, name: String): Path {
        for (index in 0..9999) {
            val destination = output.resolve(if (index == 0) name else "$name ($index)")
            if (Files.exists(destination)) continue
            try { return Files.move(stage, destination) }
            catch (_: FileAlreadyExistsException) { /* Another export claimed that name; keep both. */ }
        }
        error("同名导出过多，请更换文件名")
    }

    private fun safeDefaultName(label: String, fallback: String): String {
        val cleaned = label.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), "-").trim(' ', '.', '-')
        val short = cleaned.take(40).dropLastWhile(Char::isHighSurrogate).ifBlank { fallback.take(40) }
        return if (short.substringBefore('.').matches(Regex("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"))) "App-$short" else short
    }
}

internal fun jsonEscape(value: String): String = buildString {
    value.forEach { char ->
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (char.code < 32) append("\\u%04x".format(char.code)) else append(char)
        }
    }
}
