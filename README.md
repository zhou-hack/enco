# enco 作品源码与编译说明

enco 是面向校园场景的 Android AI 助手，支持聊天、校园看板和课表管理、截图识别，以及在授权范围内执行手机任务。

## 提交包目录

| 路径 | 内容 |
| --- | --- |
| `src/` | Android 工程，含源码、资源、单元测试、Gradle Wrapper、设计和开发记录 |
| `apk/enco-release.apk` | 可直接安装的 0.1.0 Release APK |
| `thefinal.mp4` | 作品演示视频 |
| `使用说明.md` | 安装、首次配置和体验步骤 |

## 编译环境

- JDK 17。用 `java -version` 确认版本，并将 `JAVA_HOME` 指向该 JDK。
- 在 Android Studio 的 SDK Manager 中安装 Android SDK Platform 37、Android SDK Build-Tools 36.0.0。需要通过电脑安装 APK 时，同时安装 Android SDK Platform-Tools。
- Gradle Wrapper 随源码提供，版本为 9.9.1，Android Gradle Plugin 为 9.5.1。首次构建需要联网下载 Gradle 和依赖。工程使用 Google Maven、Maven Central、Gradle Plugin Portal、JitPack 和 GitHub Releases。

## 编译步骤

1. 打开提交包的 `src/`。从 Git 仓库获取源码时，直接打开仓库根目录。该目录应包含 `settings.gradle.kts` 和 `gradlew.bat`。
2. 通过 Android Studio 打开工程并同步，或设置 `ANDROID_HOME` 为 Android SDK 目录。也可以在工程根目录创建 `local.properties`，写入 `sdk.dir=C:/Android/Sdk`，并替换成实际 SDK 路径。
3. 在工程根目录执行以下命令。

   Windows PowerShell

   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```

   macOS / Linux

   ```bash
   ./gradlew :app:assembleDebug
   ```

4. 安装构建生成的 `app/build/outputs/apk/debug/app-debug.apk`，或在连接已授权 USB 调试的手机后运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。APK 支持 Android 11 及以上。

Windows 下运行 `.\gradlew.bat :app:assembleRelease` 可生成 `app/build/outputs/apk/release/app-release-unsigned.apk`。自行发布时使用 Android SDK 的 `zipalign`、`apksigner` 和自己的签名密钥。随包的 Release APK 已用本机调试证书签名，可供评审侧载体验。

Windows 下执行以下命令可检查代码格式并运行两模块 JVM 单元测试。

```powershell
.\gradlew.bat spotlessCheck :agent-core:test :app:testDebugUnitTest
```

## 模型与第三方服务

- 聊天、视觉识别和手机任务使用用户在应用内配置的 OpenAI 兼容服务。Base URL 默认使用 Responses，也支持填写完整的 Chat Completions 接口地址。截图识别和手机任务使用支持图片输入的模型。
- 语音支持下载 SenseVoiceSmall 后在本机转写，也支持配置 OpenAI 兼容的 `POST /v1/audio/transcriptions`。按 [使用说明](使用说明.md) 配置模型和权限。
- 无障碍服务提供主屏控制。Shizuku 与本机无线调试可按需启用，后台虚拟屏需要 Shizuku 及设备支持。

## 上游设计参考与许可证

- **Mika** 的后台虚拟屏、按屏观察和悬浮任务状态为 enco 提供了设计参考。上游采用 Apache-2.0。[Mika 上游仓库](https://github.com/wangzan101/Mika)
- **dsh-go** 的无障碍优先、流式助手和任务中断为 enco 提供了设计参考。上游采用 GNU AGPL v3。[dsh-go 上游仓库](https://github.com/ccch1mneyyy/dsh-go)

enco 的源码、Prompt 和界面资源独立编写，项目采用 Apache-2.0。固定参考版本、上游原始许可文件及应用依赖见 `docs/THIRD_PARTY_NOTICES.md`，AI 辅助开发与验证记录见 `docs/devlog.md`。在提交包中，这两份文档位于 `src/docs/`。
