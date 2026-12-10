# 第三方声明

## 上游设计参考

enco 的源码、Prompt 和界面资源独立编写。下列项目的本地参考副本位于 Git 忽略的 `upstream/`，由 `scripts/init-upstream.ps1` 获取，仅供查阅设计。各参考版本的原始许可证与声明由上游仓库提供。enco 项目以根目录的 [Apache-2.0 许可证](../LICENSE) 发布。

| 项目 | 固定参考版本 | 参考范围 | 上游许可证与声明 |
|---|---|---|---|
| [Mika](https://github.com/wangzan101/Mika) | [`0c9e27d`](https://github.com/wangzan101/Mika/tree/0c9e27d1ee3df3424aa58f9cc86b243d5ad641b5) | 后台虚拟屏、按屏观察、动作复核和悬浮任务状态 | [Apache-2.0](https://github.com/wangzan101/Mika/blob/0c9e27d1ee3df3424aa58f9cc86b243d5ad641b5/LICENSE) · [上游 NOTICE](https://github.com/wangzan101/Mika/blob/0c9e27d1ee3df3424aa58f9cc86b243d5ad641b5/NOTICE) |
| [dsh-go](https://github.com/ccch1mneyyy/dsh-go) | [`ec32775`](https://github.com/ccch1mneyyy/dsh-go/tree/ec32775a412ffb126594fcfabd160df158f199d6) | 无障碍优先、流式助手、任务中断和运行状态反馈 | [GNU AGPL v3](https://github.com/ccch1mneyyy/dsh-go/blob/ec32775a412ffb126594fcfabd160df158f199d6/LICENSE) |

## 应用依赖

| 组件 | 用途 | 许可证 |
|---|---|---|
| [Kotlin](https://github.com/JetBrains/kotlin) | Kotlin 标准库 | Apache-2.0 |
| [AndroidX Activity 与 Jetpack Compose](https://github.com/androidx/androidx) | Activity 接入 Compose、Compose UI、Foundation | Apache-2.0 |
| [Multiplatform Markdown Renderer 0.46.0](https://github.com/mikepenz/multiplatform-markdown-renderer/tree/0.46.0) 与 [JetBrains Markdown 0.7.17](https://github.com/JetBrains/markdown/tree/0.7.17) | 渲染对话消息里的 Markdown（加粗、列表、代码等） | Apache-2.0 |
| [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | 协程、状态流、Android 主线程调度和任务取消 | Apache-2.0 |
| [Shizuku API 与 Provider](https://github.com/RikkaApps/Shizuku-API) | Shizuku 授权及绑定助手进程 | MIT |
| [LibADB Android BC 3.2.0](https://github.com/osservatorionessuno/libadb-android-bc/tree/3.2.0) | 本机 ADB 配对及流连接 | Apache-2.0 选项，部分文件 BSD-3-Clause。见该版本的 `COPYING` 和 `LICENSES` |
| [Bouncy Castle Java 1.84](https://www.bouncycastle.org/licence.html) | 无线调试依赖的 TLS、加密算法和自签名证书 | Bouncy Castle 许可证 |
| [AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) | 助手进程初始化隐藏 API 访问 | Apache-2.0 |
| [sherpa-onnx Android AAR 2.0.1](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.1) | 本机音频转写，包含 ONNX Runtime | [Apache-2.0](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.1/LICENSE)，ONNX Runtime 为 [MIT](https://github.com/microsoft/onnxruntime/blob/main/LICENSE) |
| [ZXing Android Embedded 4.3.0](https://github.com/journeyapps/zxing-android-embedded/tree/v4.3.0) 与 [ZXing Core 3.4.1](https://github.com/zxing/zxing/tree/zxing-3.4.1) | 扫描电脑配对二维码 | Apache-2.0 |
| [OkHttp 与 OkHttp SSE](https://github.com/square/okhttp) | 连接用户配置的模型服务，接收流式回复 | Apache-2.0 |
| [HtmlCleaner](https://htmlcleaner.sourceforge.net/license.php) | 从分享的网页和 HTML 提取正文 | BSD-3-Clause |
| [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) | 提取分享 PDF 的文字 | Apache-2.0 |
| [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) | 模型请求与响应的 JSON | Apache-2.0 |
| [AndroidX DataStore 与 Lifecycle](https://github.com/androidx/androidx) | 模型设置和聊天界面状态 | Apache-2.0 |
| [Three.js 0.170.0](https://github.com/mrdoob/three.js/tree/r170) | 校园三维地图和旋转缩放，随离线网页一并打包 | [MIT](https://github.com/mrdoob/three.js/blob/r170/LICENSE) |

## 可选下载模型

- [SenseVoiceSmall](https://huggingface.co/FunAudioLLM/SenseVoiceSmall) 由 FunAudioLLM / FunASR 开发，用于本机中文转写。App 使用 [sherpa-onnx 的 2024-07-17 INT8 导出](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07)，优先从 [ModelScope 镜像](https://modelscope.cn/models/WEAAEW/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17) 下载，并按官方导出校验 SHA-256。权重沿用 [FunASR Model Open Source License Agreement](https://github.com/modelscope/FunASR/blob/main/MODEL_LICENSE)。用户在语音设置主动下载，权重不随 APK 分发。

## 构建与测试

| 组件 | 用途 | 许可证 |
|---|---|---|
| [Gradle 与 Gradle Wrapper](https://github.com/gradle/gradle) | 构建与分发校验 | Apache-2.0 |
| [Android Gradle Plugin](https://android.googlesource.com/platform/tools/base/) | Android 构建 | Apache-2.0 |
| [Kotlin Gradle Plugin 与 Compose 编译器](https://github.com/JetBrains/kotlin) | Kotlin 与 Compose 编译 | Apache-2.0 |
| [Spotless](https://github.com/diffplug/spotless) | 格式检查与修正 | Apache-2.0 |
| [ktlint](https://github.com/pinterest/ktlint) | Kotlin 格式化 | MIT |
| [JUnit 4](https://github.com/junit-team/junit4) | JVM 单元测试 | EPL-1.0 |
| [MockWebServer](https://github.com/square/okhttp) | 模拟模型服务的 HTTP 和 SSE 响应 | Apache-2.0 |
| [tqdm](https://github.com/tqdm/tqdm) | 辅助脚本 `scripts/progress_demo.py` 的进度条，不进 APK | MPL-2.0 / MIT |

直接依赖及构建工具的版本见 [Version Catalog](../gradle/libs.versions.toml) 和 [Wrapper 配置](../gradle/wrapper/gradle-wrapper.properties)。

### HtmlCleaner

```text
Copyright (c) 2006-2014, The HtmlCleaner Project
    All rights reserved.

    Redistribution and use of this software in source and binary forms,
    with or without modification, are permitted provided that the following
    conditions are met:

 * Redistributions of source code must retain the above
      copyright notice, this list of conditions and the
      following disclaimer.

 * Redistributions in binary form must reproduce the above
      copyright notice, this list of conditions and the
      following disclaimer in the documentation and/or other
      materials provided with the distribution.

 * The name of HtmlCleaner may not be used to endorse or promote
      products derived from this software without specific prior
      written permission.

    THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
    AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
    IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
    ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
    LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
    CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
    SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
    INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
    CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
    ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
    POSSIBILITY OF SUCH DAMAGE.
```
