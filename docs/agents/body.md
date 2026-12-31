# 模块指南：设备与界面（手脚）

“手脚”和“脸”是 enco 的设备与界面层。主屏任务默认由无障碍服务读屏并执行动作，Shizuku 保留旧模式和虚拟屏。本机无线调试与 Shizuku 支持注入兜底。改动下表里的模块前，先读完根目录的 [AGENTS.md](../../AGENTS.md)，再读本文件。

## 1. 模块范围

| 模块 | 目录 | 设计文档章节 |
|---|---|---|
| 分层接口（与大脑共用） | `agent-core/src/main/kotlin/xyz/her3/enco/core/api/` | 7.1 |
| Shizuku 接入与授权 | `app/src/main/java/xyz/her3/enco/device/shizuku/` | 7.2 |
| shell 助手进程 | `app/src/main/java/xyz/her3/enco/device/shell/`、`app/src/main/aidl/xyz/her3/enco/device/shell/` | 7.2 |
| 无障碍主屏后端 | `app/src/main/java/xyz/her3/enco/device/a11y/` | 7.1、7.2 |
| 控制路由与本机无线调试 | `app/src/main/java/xyz/her3/enco/device/stage/` | 7.1、7.2 |
| `DeviceController` 实现与舞台 | `app/src/main/java/xyz/her3/enco/device/stage/` | 7.1、7.3 |
| 快捷悬浮球与任务状态 | `app/src/main/java/xyz/her3/enco/device/overlay/` | 7.3、7.4 |
| 示教录制（前台服务与事件录制器） | `app/src/main/java/xyz/her3/enco/device/demo/`、`app/src/main/java/xyz/her3/enco/ui/demo/` | 9.2 |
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

### 2.2 无障碍主屏控制

- 任务启动时选定后端。默认使用无障碍。服务不可用且无法恢复时，按通道设置回退到原 Shizuku 后端。虚拟屏使用 Shizuku。
- 自动模式启动主屏应用时先尝试本机无线调试，再尝试 Shizuku。都未能打开时走普通 Android 启动，等待用户在系统弹窗确认。无障碍可以独立操作已打开的应用。
- 无障碍在主屏按窗口读树，执行前复核窗口、控件和 Guard。先用节点动作，必要时发手势。只有手势同步拒绝才允许已选定的助手注入一次。
- 编辑框使用 `ACTION_SET_TEXT` 并读回，搜索提交需要已确认焦点和 `ACTION_IME_ENTER`。点击和滚动后按无障碍事件静默等待，再返回当前画面。
- 引导用户手动启用服务。用户可以一次性授权并启用自动恢复。恢复时只修改 enco 自己的组件项。
- 无线调试只配对和连接本机。配对码由用户输入。助手进程使用有版本号的固定流式协议，连接随任务收尾关闭。

### 2.3 三种舞台（两台测试机都是 Android 14）

| 舞台 | 要点 |
|---|---|
| 主屏 | 直接在默认屏幕上观察并执行 |
| 系统小窗 | 以自由窗口模式启动目标 App；读界面只取该窗口，截图按窗口区域裁剪，坐标按窗口换算。原生 Android 14 可能要先开启开发者选项里的自由窗口支持，各家系统的小窗实现不同，**先在两台测试机上确认能不能用** |
| 虚拟屏 | 助手进程创建，尺寸与主屏一致，画面输出到 `ImageReader`。创建后校验独立焦点和禁止抢占主屏焦点，控件与动作按屏编号限定 |

- 舞台对大脑透明：`Observation` 里的坐标统一按舞台归一化到 0–1000，截图和节点只包含舞台内的内容。节点读取保留 `viewIdResourceName` 和类名；压缩元素提供动作目标的 `resourceId`、`className` 与最近的可用 `contextLabel`，这些只作当前帧的辅助定位证据，不是永久 ID。
- 原 Shizuku 后端允许唯一且有足够定位证据的跨帧重定位。无障碍后端发现快照或控件树变动时要求重新观察。
- 虚拟屏不可用或应用拒绝启动时，在聊天里告知用户；用户可重新授权主屏任务。
- Shizuku 后端的输入通过临时剪贴板粘贴并读回验证。能安全保全原纯文本剪贴板时，完成后恢复原文；无法保全时默认覆盖，记录日志并清除本次临时内容。键盘粘贴需要已确认焦点。粘贴已派发但读回失败或内容不一致时返回结果未知。
- Shizuku 后端最多进行 3 次动作后验观察。无障碍后端在事件静默后读取新画面。任务处理时把编号元素和可用截图放在同一轮模型请求中。`ActionOutcome.channel` 记录实际通道。结果未知时重新观察并核验，防止直接重放。
- 任务进入设备前通过 `pingBinder()` 检查助手活性，失效引用清除后一次刷新并最多等待 10 秒。主屏任务中只有观察和启动允许在 `RemoteException` 后重连一次并更新 Binder；虚拟屏观察或幂等启动断线时重建舞台、重新拉起当前授权 App，并在收尾释放最新舞台。点击等动作异常按未知结果处理，不在新连接或新舞台上重放已派发动作。
- 启动、普通观察、动作后验、动作复核与执行设置 20 秒超时，超时直接结束当前任务并显示设备超时说明，不再请求模型或重发动作。助手进程用公平锁串行执行，锁等待最多 5 秒；等待锁的调用超时返回 `DEVICE_QUEUE_TIMEOUT`，属于 `NOT_EXECUTED + TIMEOUT`，与动作开始后的未知超时分开。正在执行的同步 Binder 调用无法被强制中断，不能把该机制描述成系统线程已被杀死。
- 每次助手连接记录原子代次；超时或取消会作废旧代次、清除服务引用、销毁旧助手并重新连接，断线和 Binder 死亡也使旧代次失效。只有当前代次且 Binder 存活的服务才能被新任务复用。动作协程在语义转坐标兜底前及执行返回前检查取消状态，防止已停止任务继续注入；销毁助手不能撤销已经注入的事件，也不等于同步 Binder 线程已被强制中断。

### 2.4 界面

- 界面用 Jetpack Compose Foundation 的自定义组件，界面文字全部放进 `strings.xml`。
- 界面数据只来自 `AgentEvent` 事件流和 `MemoryStore`，不直接调用 Agent 的内部实现。
- Agent 还没做好时，用 `debug` 源集里的 `FakeAgentEvents` 按脚本发出假事件，先把时间线、步骤卡片、确认流程做出来。
- 主屏使用同一个快捷悬浮球显示任务状态。运行中沿球边显示循环亮边，长按可停止。完成后显示勾，点击打开聊天中的本轮任务。悬浮球类型按后端选择 `TYPE_ACCESSIBILITY_OVERLAY` 或 `TYPE_APPLICATION_OVERLAY`。
- 主屏任务取图期间短暂隐藏 enco 浮层，无障碍截图前后核对窗口和控件树。已核对的控件挡在浮层下时，注入触摸前临时让开。空闲时，快捷球单击截取当前屏并预览校园内容。双击开始长截图并截取首屏，之后单击追加当前画面，双击结束并识别合并后的多屏内容。
- 手机任务在聊天中选择执行位置并授权一次。虚拟屏任务的状态、预览、停止和结果在聊天任务卡片内显示，执行期间隐藏 enco 的截图球及截图预览。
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
2. 安装到真机验证受影响的舞台。改动涉及手机控制时，分别核对纯无障碍执行、可用的注入兜底、原 Shizuku 模式和受影响的悬浮窗行为。
3. 在 `docs/devlog.md` 追加一条记录。
4. 按 AGENTS.md 第 10 节的格式提交。
