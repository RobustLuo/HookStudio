## HookStudio 1.1.0

Android APK 分析与 LSPosed 开发桌面工作台，MIT 开源。

### 下载

- macOS Apple 芯片 / Intel：选择对应的 arm64 / x64 ZIP，将应用拖到“应用程序”。
- Windows 10 1903+ / 11 x64：完整解压后运行 HookStudio.exe。
- Linux x64 / ARM64：解压 tar.gz 后运行 HookStudio/bin/HookStudio。
- 所有包附带 Java 17 和 SHA-256；ADB、JADX 需另行安装。JADX 可复用包内 Java。
- macOS / Windows 包未做商业签名或 Apple 公证，首次运行可能出现系统确认提示。

### 本次更新

- 统一圆角界面、SVG 图标、浅色 / 深色 / 跟随系统主题；macOS 原生标题栏同步适配。
- 手机 App 搜索与选择窗口重新设计，支持过滤、清空、快捷键、空状态和选择反馈。
- APK / Split APK 读取校验、断线重试与编码分块备用传输。
- JADX 内存限制、进度输出、工作区指纹检查及失败时保留上次结果。
- 自定义名称导出全部原始文件为 ZIP，默认桌面，保留目录结构并附 SHA-256 索引；不额外生成整合 TXT。
- Windows 启动器采用进程级 UTF-8，保留中文路径与参数，不修改系统设置。
- 支持重定向 Windows 桌面、本地化 Linux 桌面和常见外部工具安装路径。
- Gradle Wrapper、五种系统 / 架构的原生构建、回归测试、包内 Java / GUI 冒烟测试与自动发布。

### 验证范围

CI 在 macOS 15 arm64 / x64、Windows Server 2025 x64、Ubuntu 24.04 x64 / ARM64 上验证。无真实手机的 CI 会跳过可选设备测试；不同手机驱动、Android ROM 及其他系统版本仍需实际使用验证。JADX 输出可能含反编译错误，软件会记录并保留原始 APK，不能视为完整原始源码。
