package dev.hookstudio

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import javax.swing.AbstractButton
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.border.EmptyBorder
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

internal data class AppChoice(val label: String, val packageName: String) {
    override fun toString(): String = "$label（$packageName）"
}

internal fun isWindows(): Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

internal fun normalizeTool(command: String): String {
    if (command.contains(File.separator) || command.contains('/')) return command
    if (command.equals("adb", ignoreCase = true) || command.equals("jadx", ignoreCase = true)) {
        return findTool(command) ?: if (isWindows()) {
            if (command.equals("adb", ignoreCase = true)) "adb.exe" else "jadx.bat"
        } else command
    }
    return command
}

private fun <T> onEdt(action: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return action()
    val task = FutureTask(action)
    SwingUtilities.invokeAndWait(task)
    return task.get()
}

internal class HookStudioFrame(private val checkUpdates: Boolean = true) : JFrame("HookStudio") {
    private val packageField = StudioTextField("输入包名，或从手机选择 App")
    private val projectField = StudioTextField("本地项目保存目录").apply {
        name = "projectDirectory"
        text = Path.of(System.getProperty("user.home"), "HookStudioProjects").toString()
    }
    private val exportNameField = StudioTextField("例如 hookWeiChat，留空自动命名")
    private val output = StudioConsole()
    private val appLabelCache = mutableMapOf<String, String>()
    private val appNamesCache = mutableMapOf<String, AppNames>()
    private val taskRunning = AtomicBoolean(false)
    private val actionButtons = mutableListOf<AbstractButton>()
    private var cacheDeviceSerial: String? = null
    private val adb = AdbClient(log = ::log)
    private val deviceBadge = StudioBadge("设备未检测")
    private val taskStatus = studioLabel("准备就绪", 12, StudioColor.MUTED)
    private val targetSummary = studioLabel("尚未选择 App", 12, StudioColor.MUTED)
    private val stepButtons = mutableListOf<StudioStepButton>()

    init {
        defaultCloseOperation = EXIT_ON_CLOSE
        loadWindowIcon()?.let { iconImage = it }
        minimumSize = Dimension(1040, 760)
        setSize(1240, 880)
        setLocationRelativeTo(null)
        StudioTheme.bindWindow(this)

        val root = StudioRootPanel().apply { border = EmptyBorder(22, 26, 18, 26) }
        val header = studioPanel(BorderLayout(20, 0))
        val brand = studioPanel(BorderLayout(12, 0))
        brand.add(StudioLogo(loadWindowIcon()), BorderLayout.WEST)
        val titles = studioPanel(BorderLayout(0, 5))
        titles.add(studioLabel("HookStudio", 25, bold = true), BorderLayout.NORTH)
        titles.add(studioLabel("Android 分析与 LSPosed Hook 工作台", 12, StudioColor.MUTED), BorderLayout.SOUTH)
        brand.add(titles, BorderLayout.CENTER)
        header.add(brand, BorderLayout.WEST)
        val utilities = studioPanel(FlowLayout(FlowLayout.RIGHT, 10, 5))
        utilities.add(studioLabel("v${currentVersion()}", 12, StudioColor.MUTED))
        utilities.add(deviceBadge)
        utilities.add(StudioThemeButton())
        toolsButton(utilities)
        header.add(utilities, BorderLayout.EAST)
        root.add(header, BorderLayout.NORTH)

        val target = StudioSurface(BorderLayout(0, 12))
        val targetHeading = studioPanel(BorderLayout())
        targetHeading.add(studioLabel("目标应用", 15, bold = true), BorderLayout.WEST)
        targetHeading.add(targetSummary, BorderLayout.EAST)
        target.add(targetHeading, BorderLayout.NORTH)
        val targetForm = studioPanel(GridBagLayout())
        val fields = GridBagConstraints().apply {
            gridx = 0; gridy = 0; anchor = GridBagConstraints.WEST; insets = Insets(0, 0, 10, 12)
        }
        targetForm.add(studioLabel("目标包名", 12, StudioColor.MUTED), fields)
        fields.gridx = 1; fields.weightx = 1.0; fields.fill = GridBagConstraints.HORIZONTAL
        targetForm.add(packageField, fields)
        fields.gridx = 2; fields.weightx = 0.0; fields.fill = GridBagConstraints.NONE
        targetForm.add(actionButton("选择手机 App", "搜索手机应用，选择后自动读取并校验 APK", primary = true) { choosePhoneApp() }, fields)
        fields.gridx = 3; fields.insets = Insets(0, 0, 10, 0)
        targetForm.add(actionButton("检测设备", "检查手机连接和 USB 调试授权") { detectDevice() }, fields)
        fields.gridx = 0; fields.gridy = 1; fields.insets = Insets(0, 0, 0, 12)
        targetForm.add(studioLabel("项目目录", 12, StudioColor.MUTED), fields)
        fields.gridx = 1; fields.gridwidth = 3; fields.weightx = 1.0; fields.fill = GridBagConstraints.HORIZONTAL; fields.insets = Insets(0, 0, 0, 0)
        targetForm.add(projectField, fields)
        target.add(targetForm, BorderLayout.CENTER)

        val workflow = studioPanel(BorderLayout(0, 10))
        val workflowHeading = studioPanel(BorderLayout())
        workflowHeading.add(studioLabel("分析流程", 15, bold = true), BorderLayout.WEST)
        workflowHeading.add(studioLabel("选 App 自动读取 · 自动快速反编译后整合", 12, StudioColor.MUTED), BorderLayout.EAST)
        workflow.add(workflowHeading, BorderLayout.NORTH)
        val steps = studioPanel(java.awt.GridLayout(1, 3, 12, 0))
        fun step(number: Int, title: String, detail: String, action: () -> Unit) {
            val button = StudioStepButton(number, title, detail)
            registerAction(button, title, detail, action)
            stepButtons += button
            steps.add(button)
        }
        step(1, "读取 APK", "按包名从手机读取完整安装包") { pullApk() }
        step(2, "JADX 反编译", "生成可读源码，定位类和方法") { decompile() }
        step(3, "导出整合文件", "全部项目文件打包为 ZIP") { exportAiWorkspace() }
        workflow.add(steps, BorderLayout.CENTER)
        val preparation = studioPanel(BorderLayout(0, 16))
        preparation.add(target, BorderLayout.NORTH)
        preparation.add(workflow, BorderLayout.CENTER)

        val logPanel = StudioSurface(BorderLayout(0, 12))
        val logHeading = studioPanel(BorderLayout())
        val logTitle = studioPanel(FlowLayout(FlowLayout.LEFT, 8, 5))
        logTitle.add(studioLabel("运行日志", 15, bold = true))
        logTitle.add(studioLabel("任务进度与错误信息", 12, StudioColor.MUTED))
        logHeading.add(logTitle, BorderLayout.WEST)
        val clear = StudioButton("清空日志", compact = true).apply {
            toolTipText = "清空本次窗口中的日志"
            addActionListener { output.text = "" }
        }
        actionButtons += clear
        logHeading.add(clear, BorderLayout.EAST)
        logPanel.add(logHeading, BorderLayout.NORTH)
        logPanel.add(studioScroll(output), BorderLayout.CENTER)

        val exportPanel = StudioSurface(BorderLayout(0, 12)).apply { preferredSize = Dimension(300, 330) }
        val exportHeading = studioPanel(BorderLayout())
        exportHeading.add(studioLabel("整合导出", 15, bold = true), BorderLayout.WEST)
        exportHeading.add(studioLabel("ZIP", 11, StudioColor.MUTED), BorderLayout.EAST)
        exportPanel.add(exportHeading, BorderLayout.NORTH)
        val exportForm = StudioForm(GridBagLayout())
        val ec = GridBagConstraints().apply {
            gridx = 0; gridy = 0; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL; anchor = GridBagConstraints.NORTHWEST
            insets = Insets(0, 0, 7, 0)
        }
        exportForm.add(studioLabel("文件名称", 12, StudioColor.MUTED), ec)
        ec.gridy++; ec.insets = Insets(0, 0, 15, 0); exportForm.add(exportNameField, ec)
        ec.gridy++; ec.weighty = 1.0; ec.fill = GridBagConstraints.BOTH; ec.insets = Insets(0, 0, 0, 0)
        exportForm.add(studioCopy("ZIP：全部源码、资源、原始 APK 和项目文件。\n\n仅生成一个 ZIP 压缩包，保留原始目录结构。\n\n自动导出用快速模式；需重建控制流时，先点 JADX 反编译。\n\n默认保存到桌面；同名结果保留副本。").apply { rows = 12 }, ec)
        exportPanel.add(studioScroll(exportForm, StudioColor.SURFACE), BorderLayout.CENTER)
        exportPanel.add(actionButton("导出全部文件", "按自定义名称生成包含全部项目文件的 ZIP 压缩包", primary = true) { exportAiWorkspace() }, BorderLayout.SOUTH)
        val lower = studioPanel(BorderLayout(18, 0))
        lower.add(logPanel, BorderLayout.CENTER)
        lower.add(exportPanel, BorderLayout.EAST)
        val workspace = studioPanel(BorderLayout(0, 18))
        workspace.add(preparation, BorderLayout.NORTH)
        workspace.add(lower, BorderLayout.CENTER)
        root.add(workspace, BorderLayout.CENTER)

        val footer = studioPanel(BorderLayout())
        footer.add(taskStatus, BorderLayout.WEST)
        footer.add(studioLabel("本地分析 · 全量整合 · 保留原始 APK", 11, StudioColor.MUTED), BorderLayout.EAST)
        root.add(footer, BorderLayout.SOUTH)
        contentPane = root
        onTextChanged(packageField) { refreshWorkspaceState() }
        onTextChanged(projectField) { refreshWorkspaceState() }
        refreshWorkspaceState()
        if (checkUpdates) checkForUpdatesAsync(showUpToDate = false)
    }

    private fun refreshWorkspaceState() {
        val pkg = packageField.text.trim()
        val root = runCatching {
            val directory = projectField.text.trim()
            require(directory.isNotEmpty())
            Path.of(directory).resolve(requirePackageName(pkg))
        }.getOrNull()
        val hasApk = root?.let { Files.isRegularFile(it.resolve("apk/base.apk")) } == true
        val hasSources = root?.let { Files.isDirectory(it.resolve("decompiled/sources")) } == true
        targetSummary.text = if (pkg.isBlank()) "尚未选择 App" else appLabelCache[pkg] ?: pkg
        targetSummary.toolTipText = pkg
        projectField.toolTipText = projectField.text
        val current = if (!hasApk) 0 else if (!hasSources) 1 else 2
        stepButtons.forEachIndexed { index, button -> button.current = index == current }
        stepButtons[0].state = if (hasApk) "本地已有 APK · 可重新读取" else "连接手机后读取"
        stepButtons[1].state = if (hasSources) "本地已有源码 · 可重新生成" else "读取 APK 后执行"
        stepButtons[2].state = if (hasApk) "自动检查并补全反编译" else "读取 APK 后导出"
    }

    private fun checkForUpdatesAsync(showUpToDate: Boolean) {
        Thread {
            runCatching {
                val current = currentVersion()
                val request = HttpRequest.newBuilder(URI.create("https://raw.githubusercontent.com/RobustLuo/HookStudio/main/VERSION"))
                    .timeout(java.time.Duration.ofSeconds(5))
                    .header("User-Agent", "HookStudio/$current")
                    .GET()
                    .build()
                val response = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build()
                    .send(request, HttpResponse.BodyHandlers.ofString())
                if (response.statusCode() !in 200..299) return@runCatching
                val latest = response.body().trim()
                if (!isNewerVersion(latest, current)) {
                    if (showUpToDate) SwingUtilities.invokeLater {
                        StudioDialogs.message(this, "检查更新", "当前已是最新版本 $current。")
                    }
                    return@runCatching
                }
                SwingUtilities.invokeLater {
                    if (StudioDialogs.confirm(
                        this, "HookStudio 有可用更新",
                        "发现新版本 $latest（当前版本 $current）。可以打开 GitHub 更新页面查看并下载。"
                    )) openExternalUrl("https://github.com/RobustLuo/HookStudio/releases")
                }
            }.onFailure { error ->
                if (showUpToDate) SwingUtilities.invokeLater {
                    StudioDialogs.message(this, "检查更新失败", error.message.orEmpty())
                }
            }
        }.apply { isDaemon = true; name = "hookstudio-update-check" }.start()
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        fun parts(value: String) = value.trim().removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (index in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(index) { 0 }
            val right = b.getOrElse(index) { 0 }
            if (left != right) return left > right
        }
        return false
    }

    private fun loadWindowIcon(): BufferedImage? = runCatching {
        val stream: InputStream = AppResources.open("/hookstudio-icon.png") ?: return null
        stream.use { ImageIO.read(it) }
    }.getOrNull()

    private fun registerAction(button: AbstractButton, title: String, description: String, action: () -> Unit) {
        button.toolTipText = description
        button.accessibleContext.accessibleDescription = description
        button.addActionListener { runAsync(title, action) }
        actionButtons += button
    }

    private fun actionButton(title: String, description: String, primary: Boolean = false, action: () -> Unit): JButton =
        StudioButton(title, primary).also { registerAction(it, title, description, action) }

    private fun toolsButton(panel: JPanel) {
        val menu = StudioPopupMenu()
        fun item(title: String, description: String, action: () -> Unit) {
            val item = StudioMenuItem(title)
            registerAction(item, title, description, action)
            menu.add(item)
        }
        item("查看运行日志（Logcat）", "读取手机最近 300 行日志，筛选目标应用和 LSPosed/Xposed 日志") { readLogcat() }
        item("打开项目目录", "在文件管理器中查看本地项目") {
            val directory = onEdt { projectField.text.trim() }
            require(directory.isNotEmpty()) { "请填写项目目录" }
            val root = Path.of(directory).toAbsolutePath().normalize()
            require(Files.isDirectory(root)) { "项目目录尚未创建，请先读取 APK" }
            openPath(root)
        }
        menu.add(studioSeparator())
        item("检查更新", "手动检查新版本；启动时也会自动检查") { checkForUpdatesAsync(showUpToDate = true) }
        val button = StudioButton("更多工具 ▾", compact = true).apply {
            toolTipText = "手机日志、项目目录与软件更新"
            componentPopupMenu = menu
            addActionListener { menu.show(this, 0, height + 7) }
        }
        actionButtons += button
        panel.add(button)
    }

    private fun runAsync(action: () -> Unit) = runAsync("执行任务", action)

    private fun runAsync(title: String, action: () -> Unit) {
        if (!taskRunning.compareAndSet(false, true)) {
            log("当前任务尚未完成，请稍候")
            return
        }
        setTaskControlsEnabled(false)
        taskStatus.text = "正在$title…"
        taskStatus.tone = StudioColor.ACCENT
        Thread {
            var failure: String? = null
            try { action() }
            catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
                log("错误：$failure")
            } finally {
                val failed = failure != null
                SwingUtilities.invokeLater {
                    taskRunning.set(false)
                    setTaskControlsEnabled(true)
                    taskStatus.text = if (failed) "$title 未完成 · 请查看日志" else "$title 已结束"
                    taskStatus.tone = if (failed) StudioColor.ERROR else StudioColor.SUCCESS
                    refreshWorkspaceState()
                }
            }
        }.apply { isDaemon = true; name = "hookstudio-task" }.start()
    }

    private fun setTaskControlsEnabled(enabled: Boolean) {
        actionButtons.forEach { it.isEnabled = enabled }
        listOf(packageField, projectField, exportNameField).forEach { it.isEnabled = enabled }
    }

    private fun connectDevice(): AdbDevice = adb.connect().also { device ->
        if (cacheDeviceSerial != device.serial) {
            appLabelCache.clear()
            appNamesCache.clear()
            cacheDeviceSerial = device.serial
        }
        onEdt { deviceBadge.text = device.serial; deviceBadge.tone = StudioColor.SUCCESS }
    }

    private fun targetPackage(): String {
        val value = onEdt { packageField.text.trim() }
        require(value.isNotBlank()) { "请先选择手机 App，或填写目标包名后读取 APK" }
        return requirePackageName(value)
    }

    private fun projectRoot(packageName: String): Path {
        val directory = onEdt { projectField.text.trim() }
        require(directory.isNotEmpty()) { "请填写项目目录" }
        return Path.of(directory).toAbsolutePath().normalize().resolve(requirePackageName(packageName))
    }

    private fun log(message: String) {
        SwingUtilities.invokeLater {
            output.append("[${java.time.LocalTime.now().withNano(0)}] $message\n")
            output.caretPosition = output.document.length
        }
    }

    private fun detectDevice() {
        val result = Shell.run("adb", "devices", "-l")
        log(result.output.ifBlank { "没有检测到 ADB 输出" })
        check(result.exitCode == 0) { result.failure("设备检测失败") }
        val devices = parseAdbDevices(result.output)
        onEdt {
            val connected = devices.filter { it.state == "device" }
            deviceBadge.text = when {
                connected.size == 1 -> connected.first().serial
                connected.size > 1 -> "已连接 ${connected.size} 台设备"
                devices.any { it.state == "unauthorized" } -> "等待手机授权"
                else -> "未连接设备"
            }
            deviceBadge.tone = if (connected.isNotEmpty()) StudioColor.SUCCESS else StudioColor.MUTED
        }
        if (devices.any { it.state == "unauthorized" }) log("设备未授权，请在设备上确认 USB 调试授权")
        if (devices.any { it.state == "offline" }) log("检测到离线设备，请重新连接 USB")
        if (devices.count { it.state == "device" } > 1) log("检测到多个设备，请设置 ANDROID_SERIAL 指定目标设备")
    }

    private fun choosePhoneApp() {
        val device = connectDevice()
        val result = device.run("shell", "pm", "list", "packages", "-3", timeoutSeconds = 30)
        require(result.exitCode == 0) { result.output.ifBlank { "无法读取手机应用列表" } }
        val packages = result.output.lineSequence()
            .map(String::trim).filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }
            .filter { runCatching { requirePackageName(it) }.isSuccess }
            .distinct()
            .sorted()
            .toList()
        require(packages.isNotEmpty()) { "手机上没有找到第三方应用" }

        val launcherLabels = loadLauncherLabels(device)
        launcherLabels.forEach { (pkg, label) -> appLabelCache[pkg] = label }
        if (launcherLabels.isNotEmpty()) log("已快速读取 ${launcherLabels.size} 个 App 名称")

        var keyword: String? = null
        SwingUtilities.invokeAndWait {
            keyword = StudioDialogs.askText(this, "搜索手机 App", "输入应用名称或包名；留空显示全部。仅查询匹配项，避免逐个读取大型 APK。")
        }
        val query = keyword?.trim()?.lowercase() ?: return
        val matchedPackages = packages.filter { pkg ->
            pkg.lowercase().contains(query) || appLabelCache[pkg]?.lowercase()?.contains(query) == true ||
                appNamesCache[pkg]?.displayLabel(pkg)?.lowercase()?.contains(query) == true
        }
        require(matchedPackages.isNotEmpty()) { "没有匹配的 App：$query" }
        log("搜索到 ${matchedPackages.size} 个 App，仅读取匹配项名称")
        val choices = loadAppChoices(device, matchedPackages)

        var selected: AppChoice? = null
        SwingUtilities.invokeAndWait {
            selected = StudioDialogs.chooseApp(this, choices)
        }
        selected?.let { choice ->
            val pkg = choice.packageName
            onEdt { packageField.text = pkg }
            pullApk(pkg, device)
        }
    }

    private fun loadLauncherLabels(device: AdbDevice): Map<String, String> {
        val result = device.run(
            "shell", "content", "query",
            "--uri", "content://com.miui.home.launcher.settings/favorites",
            "--projection", "title:intent",
            timeoutSeconds = 20
        )
        if (result.exitCode != 0) {
            log("当前桌面不支持快速名称查询，将使用缓存名称或包名")
            return emptyMap()
        }
        return buildMap {
            result.output.lineSequence().forEach { line ->
                val label = line.substringAfter("title=", "").substringBefore(", intent=").trim()
                val pkg = Regex("component=([^/;]+)/").find(line)?.groupValues?.get(1).orEmpty()
                if (label.isNotBlank() && pkg.matches(Regex("[A-Za-z0-9_.]+"))) putIfAbsent(pkg, label)
            }
        }
    }

    private fun loadAppChoices(device: AdbDevice, packages: List<String>): List<AppChoice> {
        val aapt = findTool("aapt")
        val unresolved = packages.filter { appLabelCache[it] == null && appNamesCache[it] == null }
        if (aapt == null && unresolved.isNotEmpty()) log("未找到 aapt，未缓存的应用将显示包名；跳过 APK 名称下载")
        val tempDir = if (aapt != null && unresolved.isNotEmpty()) Files.createTempDirectory("hookstudio-app-labels-") else null
        var readCount = 0
        return try {
            packages.map { pkg ->
                val cachedNames = appNamesCache[pkg]
                val cachedLabel = appLabelCache[pkg]
                when {
                    cachedNames != null -> AppChoice(cachedNames.displayLabel(pkg), pkg)
                    cachedLabel != null -> AppChoice(cachedLabel, pkg)
                    aapt == null || tempDir == null -> AppChoice(pkg, pkg)
                    else -> {
                        readCount++
                        log("正在读取 App 名称：$readCount/${unresolved.size}")
                        val names = try {
                            val localApk = tempDir.resolve("app.apk")
                            device.pullApk(device.apkPaths(pkg).first(), localApk)
                            try { readAppNamesFromApk(localApk, aapt) }
                            finally { Files.deleteIfExists(localApk) }
                        } catch (error: Exception) {
                            if (error is InterruptedException) throw error
                            log("读取 $pkg 名称失败，使用包名：${error.message}")
                            AppNames()
                        }
                        if (names.bestLabel(pkg) != pkg) {
                            appNamesCache[pkg] = names
                            appLabelCache[pkg] = names.bestLabel(pkg)
                        }
                        AppChoice(names.displayLabel(pkg), pkg)
                    }
                }
            }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        } finally {
            tempDir?.let { directory ->
                runCatching { deleteTree(directory) }.onFailure { log("名称缓存目录清理失败：${it.message}") }
            }
        }
    }

    private fun readAppNamesFromApk(apk: Path, aapt: String? = findTool("aapt")): AppNames {
        if (aapt == null) return AppNames()
        val badging = Shell.run(aapt, "dump", "badging", apk.toString(), timeoutSeconds = 30)
        if (badging.exitCode != 0) {
            log(badging.failure("aapt 读取应用名称失败"))
            return AppNames()
        }
        return parseAppNames(badging.output)
    }

    private fun pullApk(packageOverride: String? = null, device: AdbDevice? = null) {
        val pkg = requirePackageName((packageOverride ?: targetPackage()).trim())
        if (packageOverride != null) onEdt { packageField.text = pkg }
        val root = projectRoot(pkg)
        val paths = ApkRepository(device ?: connectDevice(), ::log).download(pkg, root)
        Files.writeString(root.resolve("target.json"), "{\n  \"package\": \"${jsonEscape(pkg)}\",\n  \"apkCount\": ${paths.size}\n}\n")
        appNamesCache.remove(pkg)
        log("APK 读取完成并已校验：${paths.size} 个文件（$root）")
    }

    private fun decompile(mode: String = "auto") {
        val apk = projectRoot(targetPackage()).resolve("apk/base.apk")
        check(Files.isRegularFile(apk)) { "请先选择手机 App，或填写包名后点击“读取 APK”" }
        val apkDir = apk.parent
        val apkFiles = Files.list(apkDir).use { files ->
            files.filter { it.fileName.toString().endsWith(".apk", ignoreCase = true) }
                .sorted()
                .toList()
        }
        require(apkFiles.isNotEmpty()) { "APK 文件不存在，请先读取 APK" }
        apkFiles.forEach { file -> validationError(file)?.let { error("$file：$it，请重新读取 APK") } }
        val actualMode = if (mode == "export") exportDecompilationMode(apkFiles.sumOf(Files::size)) else mode
        val revision = apkSetRevision(apkDir)
        val outputDir = apkDir.parent.resolve("decompiled")
        val stage = Files.createTempDirectory(apkDir.parent, ".decompile-")
        try {
            val args = mutableListOf("jadx", "-m", actualMode, "-j", "2", "--no-inline-anonymous", "--no-inline-methods",
                "--no-move-inner-classes", "--no-inline-kotlin-lambda", "--no-finally", "--show-bad-code", "-d", stage.toString())
            if (actualMode != "auto") args += "--no-debug-info"
            args.addAll(apkFiles.map(Path::toString))
            log("JADX 开始处理 ${apkFiles.size} 个 APK（${when (actualMode) { "fallback" -> "大型 APK 指令模式：保留类、方法签名与原始指令"; "simple" -> "快速模式：保留类、方法签名和简化指令"; else -> "常规模式：重建控制流" }}）…")
            val result = Files.newBufferedWriter(stage.resolve("jadx-report.txt"), Charsets.UTF_8).use { report ->
                var lastProgress = 0L
                Shell.execute(CommandRequest(args, timeoutSeconds = 1800, environment = jadxEnvironment() + jadxJavaEnvironment(), onOutputLine = { line ->
                    report.appendLine(line)
                    val now = System.nanoTime()
                    if (!line.contains("progress:") || now - lastProgress >= 1_000_000_000L) {
                        log(line)
                        lastProgress = now
                    }
                }))
            }
            log(result.output.lineSequence().lastOrNull { it.isNotBlank() } ?: "JADX 已完成")
            val errors = checkJadxResult(stage, result)
            if (errors > 0) {
                val warning = "JADX 报告 $errors 处反编译错误。已保留全部生成文件与原始 APK；部分方法可能缺失或不准确，详见 decompiled/jadx-report.txt。"
                Files.writeString(stage.resolve(".jadx-incomplete"), warning + "\n")
                log("注意：$warning")
            }
            check(apkSetRevision(apkDir) == revision) { "反编译期间 APK 已变化，已保留上次结果，请重新读取并反编译" }
            Files.writeString(stage.resolve(".jadx-mode"), actualMode)
            Files.writeString(stage.resolve(".apk-revision"), revision)
            publishDirectory(stage, outputDir, ::log)
        } finally {
            runCatching { deleteTree(stage) }.onFailure { log("反编译临时目录清理失败：${it.message}") }
        }
    }

    private fun exportAiWorkspace() {
        val pkg = targetPackage()
        exportFileName(onEdt { exportNameField.text.trim() }, "automatic")
        val projectRoot = projectRoot(pkg)
        val apk = projectRoot.resolve("apk/base.apk")
        require(Files.isRegularFile(apk)) { "请先选择手机 App，或填写包名后点击“读取 APK”" }
        validationError(apk)?.let { error("$it，请重新读取目标 APK") }

        val decompiled = projectRoot.resolve("decompiled")
        val hasDecompiled = Files.isDirectory(decompiled.resolve("sources")) || Files.isDirectory(decompiled.resolve("resources"))
        val currentRevision = apkSetRevision(projectRoot.resolve("apk"))
        val decompiledRevision = decompiled.resolve(".apk-revision")
            .takeIf { Files.isRegularFile(it) }?.let(Files::readString)?.trim()
        if (!hasDecompiled || decompiledRevision != currentRevision) {
            log("尚未反编译或 APK 已变化，正在执行 JADX 快速模式，保留完整类与方法指令…")
            decompile("export")
        }

        val appNames = appNamesCache[pkg] ?: readAppNamesFromApk(apk).let { names ->
            names.copy(defaultLabel = names.defaultLabel.ifBlank { appLabelCache[pkg].orEmpty() })
        }.also { names ->
            if (names.bestLabel(pkg) != pkg) appNamesCache[pkg] = names
        }
        val result = AnalysisExporter(::log).export(AnalysisExportRequest(
            projectRoot = projectRoot,
            outputDirectory = desktopDirectory(),
            packageName = pkg,
            appNames = appNames,
            fileName = onEdt { exportNameField.text.trim() },
            apkRevision = currentRevision
        ))
        log("全部文件已整合导出：${result.directory}")
        log("完整压缩包：${result.archive.fileName}")
        log("原始文件 ${result.fileCount} 个；源码 ${result.sourceCount} 个，资源 ${result.resourceCount} 个")
        runCatching { openPath(result.directory) }.onFailure { log("导出已完成，可手动打开保存目录：${it.message}") }
    }

    private fun openPath(path: Path) {
        val command = when {
            isWindows() -> listOf("explorer.exe", path.toString())
            System.getProperty("os.name").contains("Mac", ignoreCase = true) -> listOf("open", path.toString())
            else -> listOf("xdg-open", path.toString())
        }
        Shell.run(*command.toTypedArray())
    }

    private fun openExternalUrl(url: String) {
        val command = when {
            isWindows() -> listOf("rundll32.exe", "url.dll,FileProtocolHandler", url)
            System.getProperty("os.name").contains("Mac", ignoreCase = true) -> listOf("open", url)
            else -> listOf("xdg-open", url)
        }
        Shell.run(*command.toTypedArray())
    }

    private fun readLogcat() {
        val pkg = onEdt { packageField.text.trim() }
        val result = connectDevice().run("logcat", "-d", "-t", "300")
        check(result.exitCode == 0) { result.failure("读取 Logcat 失败") }
        val lines = result.output.lineSequence()
            .filter { pkg.isBlank() || it.contains(pkg, true) || it.contains("LSPosed", true) || it.contains("Xposed", true) }
            .joinToString("\n")
        log(lines.ifBlank { "没有匹配的 LSPosed/目标包日志" })
    }
}

internal fun currentVersion(): String = AppResources.open("/version.txt")
        ?.bufferedReader()?.use { it.readText().trim() }
        ?.ifBlank { "1.0.0" }
        ?: "1.0.0"

fun main(args: Array<String>) {
    if (args.firstOrNull() == "--argument-probe") {
        System.out.write(args.drop(1).joinToString("\n").toByteArray(Charsets.UTF_8))
        System.out.flush()
        return
    }
    if (args.contentEquals(arrayOf("--version"))) {
        println("HookStudio ${currentVersion()}")
        return
    }
    if (args.firstOrNull() == "--smoke-test") {
        require(args.size == 2) { "Usage: --smoke-test <report.json>" }
        runDesktopSmokeTest(Path.of(args[1]))
        return
    }
    System.setProperty("apple.awt.application.appearance", "system")
    StudioTheme.initialize()
    SwingUtilities.invokeLater { HookStudioFrame().isVisible = true }
}
