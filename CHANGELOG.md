# 变更日志

## 未发布

### 2026-11-21

- `chore(release): 构建并验证真机 Release 安装`
- `test(campus): 记录初赛候选包的校园场景复测`
- `fix(ui): 移除校园看板的筛选按钮`
- `fix(voice): 仅长按开始录音并加强录音反馈`
- `feat(ui): 为校园卡片添加同色系描边`
- `fix(ui): 统一底部背景并为浅色外观换上暖米色`
- `feat(ui): 接入浅色与深色自适应图标`
- `feat(share): 摘要分享的网页、文字和文件`
- `fix(ui): 将首页收集箱改名为我的快递`
- `feat(voice): 校准转写后自动发送`
- `fix(ui): 让底部导航跟随系统浅色与深色外观`
- `feat(ui): 重设计深色底部导航栏`
- `feat(ui): 为校园卡片加入分类配色`
- `fix(ui): 将语音按钮放回底部导航中央`
- `feat(campus): 重排底栏并支持多项卡片指令`
- `feat(voice): 接通长按录音和转写回填`
- `feat(settings): 预留语音转写 API 设置`

### 2026-11-20

- `feat(campus): 截图日程保存后提示时间冲突`
- `docs(test): 记录初赛候选包真机回归`
- `feat(campus): 为日程和课表添加本地提醒`
- `feat(campus): 在课表内预览图片导入结果`
- `fix(ui): 键盘收起时同步恢复应用底栏`

### 2026-11-19

- `fix(ui): 减少冷启动首次弹出键盘的卡顿`
- `fix(ui): 适配高刷新率并精简底栏`
- `fix(campus): 将待办移到看板下方全宽展示`
- `fix(campus): 扩大日程分区并将待办移到右上`
- `feat(campus): 悬浮球截图识别日程并确认添加`
- `feat(campus): 看板顶部显示当前或下一节课程`
- `feat(campus): 将看板划分为待办、重要日期和收集箱`
- `fix(campus): 看板默认展示事项并移除课程分区`
- `feat(campus): 支持课程拖动和删除并补齐第12节作息`
- `fix(campus): 修正旧课程节次错位与整周展示`
- `feat(campus): 采用学校作息并识别图片课表节次`
- `feat(campus): 接入七天课表网格与图片导入`
- `feat(ui): 加入玻璃底栏、课表与 AI 卡片详情`
- `feat(campus): 首页与聊天共用结构化卡片`

### 2026-11-18

- `feat(campus): 接入校园卡片看板与 AI 键盘指令`
- `docs(roadmap): 优先交付语音校园看板并顺延手机控制验收`
- `fix(device): 修复澎湃 OS 主屏点击与自动锁屏设置`
- `feat(device): 按需申请获取应用列表权限`

### 2026-11-17

- `docs(test): 记录四款应用的虚拟屏回归结果`
- `fix(device): 通用输入统一剪贴板粘贴并完成虚拟屏实测`
- `api: 统一手机操控入口、单次授权与输入焦点`
- `feat(device): 接通通用应用操控与聊天内虚拟屏`
- `fix(build): 补齐本机网络安全策略的子域声明`
- `docs(ui): 将虚拟屏任务交互放入聊天区`
- `fix(device): 稳定操控任务浮层并统一应用导航`
- `fix(device): 分离通用主屏读屏与 Shizuku 动作执行`
- `fix(device): 排除 enco 自身画面并重试被占用的读屏连接`
- `fix(agent): 核验通用应用停滞画面后汇报任务结果`
- `feat(agent): 手机任务默认完全允许并跳过普通操作确认`
- `fix(device): 页面切换时重试空截图并校正动作复核`
- `fix(agent): 阻止重复点击已聚焦输入框导致任务停滞`
- `fix(device): 通用应用启动失败时使用系统 launcher 兜底`
- `feat(agent): 接入已安装应用的通用主屏操控`
- `fix(agent): 限制 Gmail 列表滚动重试次数`
- `feat(agent): Gmail 支持按标题统计与软步数预算`
- `docs(test): 记录 VPN 接通后的 Gmail 真机复测`
- `docs(test): 记录全量检查与 Gmail 真机回归`
- `fix(agent): 到达 WLAN 页面后立即核验并完成`
- `feat(ui): 按 DSH Go 的布局重做聊天与手机操控界面`
- `feat(agent): 接入系统设置任务的规划与核验`

### 2026-11-16

- `fix(agent): 核验当前邮件后才提交对应正文`
- `fix(device): 识别 Gmail 已聚焦的替代搜索框`
- `fix(device): 在 App 进程退出后恢复无障碍截图服务`
- `feat(device): 接入悬浮球截图问答与无障碍截图兜底`

### 2026-11-15

- `fix(agent): 让模型通过 Shizuku 搜索和阅读 Gmail 正文`
- `feat(chat): 由模型决定是否返回 enco 展示任务结果`
- `fix(ui): 在当前应用显示带绿色动效的任务完成提示`
- `feat(chat): 通过工具调用发起手机操控并回传结果`

### 2026-11-14

- `docs(android): 记录 M0 与主屏原语真机验收`
- `feat(device): 增加主屏 Stage 与通用文本输入`
- `feat(device): 读取主屏控件并注入通用动作`
- `feat(device): 增加用户触发的一键权限授予`
- `feat(agent): 增加通用控件压缩与屏幕回放`
- `api: 补全核心接口并适配现有模型客户端`
- `fix(device): 修复微信整段粘贴并安全恢复剪贴板`
- `docs(android): 记录截图按钮与通知关闭真机验证`
- `refactor(ui): 将主屏操控面板精简为截图按钮`
- `feat(device): 拆分任务状态条与日程快捷悬浮球`
- `feat(device): 重设计任务悬浮球并支持贴边拖动`
- `fix(device): 通过 Shizuku 直接打开任务应用`
- `feat(agent): 支持微信聊天发送与 Gmail 只读任务并重做任务胶囊`
- `feat(ui): 常驻顶部悬浮球并提供任务菜单`
- `feat(chat): 用模型判断手机任务并提供三种授权选项`
- `feat(ui): 新增顶部任务状态胶囊`
- `feat(agent): 聊天发起长任务并增加微信确认流程`
- `api: 接通主屏单 Agent 的设置浏览流程`

### 2026-11-13

- `feat(chat): 新增流式聊天与模型设置`
- `feat(ui): 重设计主屏操控首页与悬浮面板`
- `feat(device): 实现主屏截图与手动操控`
- `feat(device): 接入 Shizuku 授权与助手进程`
- `docs(android): 记录 Debug 版真机安装与启动验证`

### 2026-11-12

- `docs(workflow): 规定每项工作提交并同步变更日志`
