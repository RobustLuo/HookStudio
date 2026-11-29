# 参与贡献

欢迎提交 Issue 和 Pull Request。请先说明复现步骤、操作系统与架构、HookStudio / ADB / JADX 版本和期望行为；日志请删去设备序列号、个人路径及目标应用隐私信息。

## 开发

需要 JDK 17。macOS 需安装 Xcode Command Line Tools；Windows 打包需 Windows SDK 的 Manifest Tool（`mt.exe`），会给包内启动器设置 UTF-8 代码页。

```sh
./gradlew test
./gradlew build archiveDesktop
python3 scripts/verify-package.py
```

Windows 用 `gradlew.bat`；Linux GUI 验证可用 `xvfb-run -a python3 scripts/verify-package.py`。打包测试需要 Python 3.10+。请维持现有 Kotlin/JVM Swing 架构，复用主题与圆角控件，增加与改动相关的回归测试。

ADB、JADX 和手机均不是普通单元测试的前提。真机测试通过 `HOOKSTUDIO_DEVICE_TEST_PACKAGE` 主动启用，只读指定应用，不要将测试 APK 或设备日志加入 Git。

## 发布

1. 修改 `VERSION` 与 `docs/RELEASE_NOTES.md`。
2. 确认 main 分支的五种桌面构建均通过，检查 GUI 快照。
3. 创建与版本匹配的 `v<版本>` 标签并推送。
4. CI 重新测试、打包并校验；全部成功后才创建公开 Release 和上传五个平台包、SHA-256 文件。

切勿提交签名密钥、访问令牌、个人配置或反编译结果。图标 SVG 是本项目资源；ADB、JADX 不随软件分发，请保留发布包中的第三方运行库许可证。
