# 模块指南：设备与界面（手脚）

“手脚”和“脸”是 enco 的设备与界面层。Shizuku 执行动作，无障碍服务提供只读主屏观察。改动下表里的模块前，先读完根目录的 [AGENTS.md](../../AGENTS.md)，再读本文件。

## 1. 模块范围

| 模块 | 目录 | 设计文档章节 |
|---|---|---|
| 分层接口（与大脑共用） | `agent-core/src/main/kotlin/xyz/her3/enco/core/api/` | 7.1 |
| Shizuku 接入与授权 | `app/src/main/java/xyz/her3/enco/device/shizuku/` | 7.2 |
| shell 助手进程 | `app/src/main/java/xyz/her3/enco/device/shell/`、`app/src/main/aidl/xyz/her3/enco/device/shell/` | 7.2 |
| 无障碍读屏 | `app/src/main/java/xyz/her3/enco/device/a11y/` | 7.1、7.2 |
| `DeviceController` 实现与舞台 | `app/src/main/java/xyz/her3/enco/device/stage/` | 7.1、7.3 |
| 任务状态条、悬浮球 | `app/src/main/java/xyz/her3/enco/device/overlay/` | 7.3、7.4 |
| 语音 | `app/src/main/java/xyz/her3/enco/device/voice/` | 7.5 |
| 通知监听、前台服务 | `app/src/main/java/xyz/her3/enco/device/service/` | 10 |
| 界面 | `app/src/main/java/xyz/her3/enco/ui/`（`settings/model/` 和 `confirm/` 见 [brain.md](brain.md)） | 4.1 |
| 字符串 | `app/src/main/res/values/strings.xml` | – |

Agent、模型、记忆、校园逻辑见 [brain.md](brain.md)。

**技术选型**：先读 [tech-stack.md](../tech-stack.md) 的第 2 节（构建）、3.2 节（界面）、3.3 节（设备层）、3.5 节（测试）、第 4 节（系统 API）、6.4–6.5 节（Shizuku、助手进程、并发的约定）。

## 2. 工作方式

### 2.1 Shizuku 与助手进程

- 用 Shizuku 的 **UserService** 启动助手进程，代码打包在 enco 的 APK 里，以 shell 身份（uid 2000）运行，通过 AIDL 和 App 通信。
- 助手进程通过 `UiAutomation` 复核窗口并注入输入，也提供读屏和截图：
  - 连接时带 `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`，不会挤掉用户已开启的无障碍服务，也不会挤掉 enco 自己的无障碍服务。
  - 需要读取多个窗口时开启“获取交互窗口”的标志，用 `getWindowsOnAllDisplays()` 按屏幕编号取窗口。
  - 注入的输入事件要设置目标屏幕编号，保证点到正确的舞台上。
- `uiautomator dump`、`screencap`、`input` 这些命令只作为兜底，不要作为主要路径（每次要 0.5–2 秒）。
- **隐藏 API 只能在 `device/shell/` 里使用**，App 进程不调用。
- AIDL 接口只开放固定能力（读界面、截图、注入输入、启动 App、管理舞台、给 enco 自己授权），**不要加执行任意命令的方法**。
- 有了 shell 权限后自动授予：悬浮窗（`appops`）、通知读取（`cmd notification allow_listener`）、运行时权限（`pm grant`）、电池优化白名单（`dumpsys deviceidle whitelist`），并自动开启 enco 的无障碍服务（在 `enabled_accessibility_services` 原有列表后追加，不动别的服务）。授权只能由用户点击触发，命令使用固定参数列表；App 必须复查系统实际状态并保留手动设置降级。

### 2.2 无障碍读屏

- 通用主屏任务优先用无障碍读控件树和截图，窗口归属不一致时丢弃。无障碍未就绪时由 Shizuku 读屏。
- 点击、滑动、输入、返回和启动应用由 Shizuku 执行。执行前由助手进程重新取得并核对窗口及动作目标，短时拿不到帧时重试读取。
- Shizuku 停止时，无障碍仍提供悬浮球截图。手机操控任务需要 Shizuku 连接。
- 开启方式：Shizuku 运行时自动开启，并在服务被系统停掉时自动重开。从没启动过 Shizuku 时，引导页要教用户手动开启：Android 13+ 先在“应用信息”右上角菜单里点“允许受限制的设置”，再去无障碍设置里打开 enco。
- 服务配置只申请读取窗口内容和截图，描述文字写清用途。

### 2.3 三种舞台（两台测试机都是 Android 14）

| 舞台 | 要点 |
|---|---|
| 主屏 | 直接在默认屏幕上观察并执行 |
| 系统小窗 | 以自由窗口模式启动目标 App；读界面只取该窗口，截图按窗口区域裁剪，坐标按窗口换算。原生 Android 14 可能要先开启开发者选项里的自由窗口支持，各家系统的小窗实现不同，**先在两台测试机上确认能不能用** |
| 虚拟屏 | 助手进程创建，尺寸与主屏一致，画面输出到 `ImageReader`。创建后校验独立焦点和禁止抢占主屏焦点，控件与动作按屏编号限定 |

- 舞台对大脑透明：`Observation` 里的坐标统一按舞台归一化到 0–1000，截图和节点只包含舞台内的内容。
- 虚拟屏不可用或应用拒绝启动时，在聊天里告知用户；用户可重新授权主屏任务。
- 自动输入统一通过临时剪贴板粘贴并读回验证，不直接向控件写入文字。成功保留原剪贴板内容后才能临时修改；输入框未暴露粘贴动作时注入系统粘贴键。

### 2.4 界面

- 界面用 Jetpack Compose Foundation 的自定义组件，界面文字全部放进 `strings.xml`。
- 界面数据只来自 `AgentEvent` 事件流和 `MemoryStore`，不直接调用 Agent 的内部实现。
- Agent 还没做好时，用 `debug` 源集里的 `FakeAgentEvents` 按脚本发出假事件，先把时间线、步骤卡片、确认流程做出来。
- 主屏的快捷悬浮球与手机任务状态条是两个独立窗口：快捷球在打开 App 或授权返回后默认显示，任务状态条只在非 idle 状态出现。悬浮球类型按后端选择 `TYPE_ACCESSIBILITY_OVERLAY` 或 `TYPE_APPLICATION_OVERLAY`。
- 任务观察时保持悬浮窗可见，按窗口在屏幕上的范围遮罩交给模型的位图。窗口移动时丢弃该帧。已核对的控件挡在浮层下时，注入触摸前临时让开；依赖图像定位的点按避开遮罩。快捷球单击截取无浮层截图并在顶部预览识别到的日程，确认后写入看板。双击把图片放入聊天输入区。
- 手机任务在聊天中选择执行位置并授权一次。虚拟屏任务的状态、预览、停止和结果在聊天任务卡片内显示，执行期间隐藏 enco 的截图球及任务悬浮窗。
- Android 14 的前台服务必须声明类型（执行任务用 `specialUse`，语音用 `microphone`），并在清单里声明对应权限。

### 2.5 和大脑的对接点

| 手脚提供 | 大脑怎么用 |
|---|---|
| `DeviceController`（`ShizukuDevice`） | Agent 通过它观察屏幕、执行动作 |
| `Observation`（原始节点 + 截图） | 压缩成元素列表 |
| 通知监听采集到的原始通知 | 交给 `campus/` 的提取函数 |

| 大脑提供 | 手脚怎么用 |
|---|---|
| `Action` 定义 | 负责执行 |
| `AgentEvent` 事件流 | 时间线、步骤卡片、悬浮球状态、确认请求 |
| `MemoryStore` | 记忆与技能管理页 |

## 3. 真机调试常用命令

| 目的 | 命令 |
|---|---|
| 用 USB 启动 Shizuku | `adb shell sh /storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh` |
| 安装 | `.\gradlew.bat :app:installDebug` |
| 日志 | `adb logcat -s enco:* AndroidRuntime:E` |
| 截屏 | `adb exec-out screencap -p > screen.png` |
| 查看所有屏幕（含虚拟屏） | `adb shell dumpsys display` |
| 查看各屏上的任务 | `adb shell dumpsys activity activities` |
| 对照系统导出的控件树 | `adb shell uiautomator dump /sdcard/ui.xml` 后 `adb pull /sdcard/ui.xml` |

改动设备层之后，**必须在真机上实际跑一遍**，用日志和截图确认结果，不要只凭推测说“应该可以”。

## 4. 当前任务

按 [roadmap.md](../roadmap.md) 第 3 节找到今天的日期对应的任务。开始前先确认上一个阶段的验收标准是否达成，没达成的优先补上。

## 5. 完成一块工作后

1. `.\gradlew.bat :app:assembleDebug` 通过；改了 `api/` 还要 `.\gradlew.bat :agent-core:test` 通过。
2. 安装到真机验证受影响的舞台。改动涉及无障碍时，分别核对只读观察、Shizuku 执行动作，以及 Shizuku 停止时的悬浮球截图。
3. 在 `docs/devlog.md` 追加一条记录。
4. 按 AGENTS.md 第 10 节的格式提交。
