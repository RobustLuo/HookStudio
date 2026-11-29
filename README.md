# HookStudio

<p align="center">
  <img src="src/main/resources/hookstudio-icon.svg" width="128" alt="HookStudio 图标">
</p>

**HookStudio 是一个面向 Android 开发者和 LSPosed 用户的桌面工作台。**
它可以连接真实 Android 手机，读取已安装的 App 和 APK，调用 JADX 反编译源码，再按自定义文件名导出完整 ZIP 压缩包，便于本地检索或交给 AI 分析。

![HookStudio 主界面](docs/images/hookstudio-preview.png)

## 它能做什么

- 通过 ADB 检测手机和 USB 调试状态
- 实时读取手机已安装 App 的名称与包名
- 按 App 名称或包名搜索，避免逐个浏览大量应用
- 从设备读取目标 APK，并保存到本地项目目录；传输中断时自动重连、重试，必要时改用编码分块读取
- 校验 APK 大小和文件结构，完整读取所有 Split APK 后才替换本地文件，失败保留上次结果
- 调用 JADX 反编译 Java/Kotlin 源码和资源
- 自定义文件名导出包含全部项目文件的 ZIP 压缩包
- 保留原始 APK、所有 Split APK、源码、资源与空目录，并附逐文件 SHA-256 索引和分析提示词
- 查看目标应用相关的 Logcat 日志
- 支持 macOS、Windows 和 Linux 开发环境

## 工作流程

```text
连接 Android 手机
        ↓
搜索并选择手机 App（自动读取 APK）
        ↓
填写导出文件名（可留空）
        ↓
导出全部文件（自动检查并补全反编译）
        ↓
获得完整 ZIP，解压后分析类和方法
```

## 下载与安装

从 [GitHub Releases](https://github.com/RobustLuo/HookStudio/releases) 下载与你的系统和 CPU 架构匹配的压缩包。每个包附 SHA-256 校验文件，并包含独立 Java 17 运行时；启动 HookStudio 和调用 JADX 时均可使用它，无需另外安装 Java。JADX、ADB 需要单独安装，未随软件分发。

| 系统 | 下载文件 | 启动方式 |
| --- | --- | --- |
| macOS Apple 芯片 | `HookStudio-版本-macos-arm64.zip` | 解压，将 `HookStudio.app` 拖到“应用程序”后打开 |
| macOS Intel | `HookStudio-版本-macos-x64.zip` | 同上 |
| Windows 10 1903+ / 11 x64 | `HookStudio-版本-windows-x64.zip` | 完整解压后运行 `HookStudio/HookStudio.exe` |
| Linux x64 | `HookStudio-版本-linux-x64.tar.gz` | `tar -xzf 文件名` 后运行 `./HookStudio/bin/HookStudio` |
| Linux ARM64 | `HookStudio-版本-linux-arm64.tar.gz` | 同上 |

请保留整个应用目录，不要只移动可执行文件。macOS 包目前未做 Apple 开发者签名和公证，首次运行可能需要在“系统设置 → 隐私与安全性”中允许打开。Windows 包也未做商业代码签名。

CI 实际验证 macOS 15（Apple 芯片 / Intel）、Windows Server 2025 x64 和 Ubuntu 24.04（x64 / ARM64）；其他系统版本需自行验证。Linux 需要图形桌面和系统中文字体，Ubuntu 可安装 `fonts-noto-cjk`；Wayland 环境需要 XWayland。应用没有 Android、iOS 或浏览器客户端，以上“跨平台”指桌面端。

### 配置手机工具

- 安装 [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools)，提供 `adb`。
- 安装 [JADX](https://github.com/skylot/jadx)，将 `jadx` 或 `jadx.bat` 所在目录加入 `PATH`。也会搜索用户目录下的 `jadx/bin`、`Downloads/jadx/bin`、`Applications/jadx/bin`。
- 从桌面启动时会搜索常见 Android SDK、Homebrew 和 Linux 本地工具目录；Windows 支持 `ANDROID_HOME`、`ANDROID_SDK_ROOT` 和默认 SDK 目录。
- 手机开启 USB 调试并允许当前电脑调试。Windows 设备可能还需要厂商 USB 驱动；Linux 可能需要设置设备的 udev 权限。
- 多设备连接时，用 `ANDROID_SERIAL` 指定目标。

软件不会自动修改手机系统或安装 Hook 模块。发布包调用 JADX 时优先使用软件附带、已经验证的 Java，避免系统 Java 的中文代码页或版本差异；源码运行时会保留开发者设置的 `JAVA_HOME`。

## 从源码构建

需要 **JDK 17**，无需全局安装 Gradle；仓库提供校验 SHA-256 的 Gradle Wrapper。macOS 还需 Xcode Command Line Tools（`xcode-select --install`），用于构建双架构原生标题栏组件。Windows 打包还需 Windows SDK 的 `mt.exe`（Manifest Tool），用于给应用和包内 Java 启动器启用进程级 UTF-8，避免英文系统损坏中文路径；不会修改系统区域设置或电脑上其他 Java。

macOS / Linux：

```bash
./gradlew run
./gradlew clean build archiveDesktop
```

Windows：

```bat
gradlew.bat run
gradlew.bat clean build archiveDesktop
```

统一输出：`build/releases/`。本地打包只生成当前系统和当前 CPU 架构的应用；跨系统包由 GitHub Actions 的对应原生运行器构建，不能在 macOS 上直接生成 Windows 运行时。

也可运行 `package-macos.command`、`package-windows.bat` 或 `package-linux.sh`。macOS 脚本默认只打包；执行 `./package-macos.command --install` 可安装到 `~/Applications/HookStudio.app` 并创建桌面快捷方式，安装前需退出旧版。开发热重载脚本 `dev-run.command` 仅适用于 macOS，另需 `fswatch`。

应用启动时会在后台读取 GitHub 的 `VERSION` 检查更新；也可点击“更多工具 → 检查更新”。更新需要手动下载安装，不会自动替换应用。

## 界面布局

- 顶部“目标应用”：填写包名或搜索手机 App，并设置项目目录。
- 中部“分析流程”：读取 APK、JADX 反编译、导出整合文件，可分别执行。
- 左下“运行日志”：显示实际任务输出和错误；底部状态栏提示任务状态。
- 右下“整合导出”：填写自定义文件名称，点击“导出全部文件”，生成包含全部项目文件的 ZIP 压缩包。
- “更多工具”：手机 Logcat、打开项目目录和检查更新。

界面提供深色、浅色和跟随系统三种主题，圆角控件、应用搜索、选择列表、菜单、滚动条和更新提示同步适配。macOS 主窗口和弹窗的原生标题栏也随主题切换，保留原生窗口按钮与拖动、缩放操作。

点击右上角的主题按钮（默认显示“跟随系统”）即可切换，选择会自动保存，重启后继续使用。跟随系统时会在后台检测系统外观变化；切换主题保留当前输入、日志、选择和任务状态。

[查看深色模式预览](docs/images/hookstudio-preview-dark.png)

应用图标以代码括号和 Hook 钩子组合而成，SVG 矢量源文件保留在 `src/main/resources/hookstudio-icon.svg`；窗口 PNG、Windows ICO 和 macOS 打包图标使用同一套图形。

## 自定义名称导出全部文件

1. 连接已开启 USB 调试的手机；可点击“检测设备”确认连接。
2. 点击“选择手机 App”，搜索并选择目标应用，软件会自动读取和校验 APK。
3. 在右侧“文件名称”填写名称，例如 `hookWeiChat` 或 `微信分析`；留空时按应用名称和时间自动命名。不需要填写类名或方法名。
4. 点击“导出全部文件”（流程第 3 步“导出整合文件”也执行相同操作）。软件自动检查结果是否对应当前 APK，必要时先运行 JADX 快速模式；已有当前 APK 的常规模式结果时会直接复用。

软件默认直接在桌面创建以文件名称命名的导出文件夹：

```text
~/Desktop/hookWeiChat/
└── hookWeiChat.zip
```

- **ZIP**：按项目原始相对路径保留全部文件和空目录，包括 `apk/` 中所有 APK、`decompiled/sources/` 中的源码、`decompiled/resources/` 中的资源及其他项目文件。
- **只生成 ZIP**：不再生成额外的整合 TXT，也不会在压缩包内附带合并文本。项目原有的 `.txt` 等文件仍按原路径完整保留。
- ZIP 的 `_HookStudio/` 下附 `file-index.tsv` 逐文件字节数和 SHA-256 索引、导出统计以及 `AI_PROMPT.md`。若项目已有同名目录，导出元数据会使用另一个名称。

同名导出会新建 `hookWeiChat (1)` 等目录，保留之前结果。导出采用临时目录，完整检查 ZIP 每项大小与 CRC，确认项目和 APK 未变化后才发布；失败会清理本次临时文件。

其他按钮：

- **读取 APK**：已知包名时手动读取，或重新读取手机上更新后的 APK。
- **JADX 反编译**：用常规模式重建控制流并重新生成源码和资源。大型 App 需要较多时间与内存；只需导出时可直接使用“导出全部文件”。
- **更多工具 → 查看运行日志（Logcat）**：读取手机最近 300 行日志并按目标包名或 LSPosed/Xposed 筛选。
- **更多工具 → 打开项目目录**：在文件管理器中查看本地项目。
- **更多工具 → 检查更新**：手动检查软件版本，启动时也会自动检查。

JADX 默认使用 2 个工作线程，堆内存限制为物理内存的八分之三（1–6 GiB，无法检测时为 2 GiB），避免默认大堆导致桌面频繁换页；若用户已在 `JAVA_OPTS` 或 `JADX_OPTS` 设置 `-Xmx`，则保留该设置。自动导出对小于 128 MiB 的 APK 使用 `simple` 快速模式，可能含 `goto`；大型 APK 使用 `fallback` 指令模式，避免保留巨大的分析图。两者均保留类、方法签名与方法指令并忽略调试变量名，不代表可编译的原始 Java 源码；“JADX 反编译”按钮使用 `auto` 常规模式重建控制流。两种模式都保留独立类和方法，避免额外内联；导出提示词和元数据会标明实际模式。运行时持续显示实际进度，完整报告保存在 `decompiled/jadx-report.txt`。若 JADX 已完成但报告部分方法错误，仍可导出全部生成文件与原始 APK；日志、提示词和 ZIP 元数据会明确标注，不能把这类结果当作完整无误的原始源码。进程崩溃、参数错误或超时则保留上次结果。

分析工具有输入大小限制时，可从 ZIP 中选择相关源码与资源分批分析。JADX 结果不等同于原始源码，反编译中的错误或缺失需要结合原始 APK 核对。

## 传输故障与验证

如果日志停在 `[0%] /data/app/.../base.apk`，通常是 ADB 传输或设备连接中断，路径中的 `~~` 本身不需要处理。HookStudio 会先等待同一台设备重连，再关闭压缩重试；仍失败时自动使用编码分块读取，按字节数确认每一块，并跳过已经成功写入的块。日志会显示重试原因和进度。

所有 APK 先下载到临时目录，验证大小和 APK 结构后再整体替换正式目录。下载失败不会把残缺文件交给 JADX；重新读取时也会清理上一版本多余的 Split APK。反编译结果通过 APK 内容指纹关联，避免更新 APK 后导出旧源码。若持续提示连接失败，请检查 USB 线、接口和手机的调试授权。

未安装 `aapt` 时，应用列表会使用桌面已提供的名称或包名，不会为了查询名称额外下载大型 APK。连接多个设备时，请用 `ANDROID_SERIAL` 环境变量指定目标。

运行自动回归测试：

```bash
./gradlew test
```

连接已授权的手机后，可选择执行真机测试（会读取指定应用到 `build/device-smoke/`，并比对手机与本地 APK 的 SHA-256）：

```bash
HOOKSTUDIO_DEVICE_TEST_PACKAGE=com.example.app ./gradlew test --tests dev.hookstudio.DeviceIntegrationTest --rerun-tasks
```

## 自动验证与发布

每次提交由 GitHub Actions 在上述五种系统 / 架构组合上分别执行：

1. 单元及回归测试，覆盖 ADB 重试、完整 APK / Split APK 读取、JADX 状态、ZIP 原始文件保留、校验和、主题、应用筛选和平台路径。
2. 用 `jpackage` 生成含 Java 的应用并归档，生成 SHA-256 校验文件。
3. 校验归档内容，将应用解压到含中文、空格和特殊字符的路径，通过包内原生启动器运行 GUI 冒烟测试。
4. 检查包内 Java 可执行文件、主界面、深色 / 浅色 / 系统主题、应用搜索 / 清空 / 选择及空状态；macOS 还检查原生外观库能加载。
5. 上传测试报告、界面快照与通过验证的发布包。仅在全部构建成功且标签与 `VERSION` 一致时发布 GitHub Release。

本地也可对安装包验证（需 Python 3.10+ 和图形会话）：

```bash
./gradlew archiveDesktop
python3 scripts/verify-package.py
# 无桌面的 Linux：xvfb-run -a python3 scripts/verify-package.py
```

普通 CI 不连接手机，会跳过可选真机测试；Windows 批处理专项测试仅在 Windows 执行。真实 USB、驱动及不同 Android ROM 的行为需要连接对应设备验证，不能用 CI 替代。

## 项目结构

```text
src/main/kotlin/dev/hookstudio/   # Swing UI、平台适配、ADB、JADX 和完整导出
src/main/native/macos/           # macOS 原生外观 JNI 组件
src/main/resources/              # SVG / PNG / ICO 图标及版本资源
src/test/kotlin/dev/hookstudio/   # 自动回归与可选真机测试
scripts/                        # 图标生成、发布包与 GUI 验证
.github/workflows/build.yml      # 五种桌面系统 / 架构构建及 Release
```

## 参与贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md)。请不要提交 APK、手机日志、个人配置或分析导出。漏洞报告方式见 [SECURITY.md](SECURITY.md)。

## 技术栈

Kotlin/JVM、Swing、Gradle Wrapper、ADB、JADX、`jpackage`。保持原生桌面架构，不依赖 Electron 或浏览器运行时。

## 使用说明

HookStudio 是 APK 分析和 LSPosed 开发辅助工具，不会自动修改手机系统或目标应用。请只分析你拥有或获授权测试的应用，并遵守当地法律、应用许可协议和隐私要求。

## 开源协议

本项目采用 [MIT License](LICENSE)。源码及发布包不包含第三方 APK 或本地分析结果；发布包包含 OpenJDK 运行时及其许可证文件，Kotlin 运行库采用 Apache-2.0 许可。
