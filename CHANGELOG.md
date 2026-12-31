# 变更日志

## 未发布

### 2026-12-31

- `chore(archive): 留存长截图、屏幕文本处理改动和项目资料`

### 2026-12-15

- `feat(relay): 单独授权向电脑同步本地聊天、个人记忆和示教技能`
- `docs(overview): 新增 enco 校园 AI 助手项目概览`

### 2026-12-14

- `feat(relay): 同步校园看板与电脑续聊附件并支持图片预览`

- `feat(relay): 手机图片附件默认在聊天内预览并支持缩放`

- `feat(relay): 手机附件默认选择应用打开并保留另存为`

- `fix(relay): 校验下载后再打开保存窗口并重试中断的连接`

- `feat(relay): 在原聊天页下载电脑续聊文件并显示过期状态`

- `fix(relay): 通过本机配置为旧绑定提供兼容地址`

- `fix(ui): 从已绑定电脑设置确认开启或关闭看板同步`

- `feat(relay): 按配对授权同步校园看板和课表节次`

- `feat(relay): 在电脑续聊回复下显示已核验的本地产物`

### 2026-12-13

- `refactor(settings): 移除截图敏感内容遮盖开关入口`
- `feat(campus): 点击上课提醒打开教室地图并显示紧凑课程卡片`
- `fix(campus): 仅二楼显示风雨长廊实体并移除独立正门视角`
- `fix(campus): 让风雨长廊外墙贴合地图地面`
- `fix(campus): 按 FSVC999 调整教学楼正门与南立面比例`
- `feat(campus): 增加教学楼正门视角并细化校园门楼和外墙`
- `fix(campus): 平滑教室地图从鸟瞰到楼层的过渡`

### 2026-12-11

- `feat(device): 悬浮球长截图识别多屏校园内容`

### 2026-12-10

- `feat(agent): 发送前在本机遮盖手机号、证件号、验证码和密码框`
- `feat(device): 示教录制用户操作并保存为技能`
- `feat(agent): 手机任务按触发词参考已保存的技能`
- `fix(device): 控件树过大时示教录制按敏感页面暂停，截图无法检查时给出提示`
- `fix(agent): 任务卡片的遮盖处数按画面去重，不再随观察次数累加`
- `test(agent): 验证已保存的技能进入发给模型的请求`
- `docs(devlog): 记录真机检查的结果与仍未验证的部分`
- `fix(agent): 录制时以动作所在页面为基准判断是否生效，离开密码页后不误记`
- `refactor(agent): 录制过程的判断提取为不依赖 Android 的状态机并补充测试`
- `fix(memory): 技能编号不再重复使用，新版能读取旧版保存的技能`
- `fix(ui): 技能没有保存成功时留在确认页并提示`

### 2026-12-09

- `chore(scripts): 添加两分钟 tqdm 进度条演示脚本`
- `feat(relay): 在应用内扫描电脑配对二维码`
- `feat(chat): 在聊天顶部选择手机或电脑执行`
- `feat(relay): 接入手机转交电脑与 IP 直连`
- `feat(campus): 使用卫星底图并展开教学楼楼层`
- `feat(campus): 在楼层视图保留模糊卫星底图`
- `fix(campus): 将六楼平面轮廓对齐五楼`
- `feat(campus): 为教室门口视图保留卫星底图`
- `fix(campus): 补齐 F 南区楼层轮廓`
- `fix(campus): 将 F 南区高层楼板与其他支翼对齐`
- `feat(ui): 为工具栏、按钮、开关和浮层加入动效`
- `feat(chat): 电脑对话并入聊天页并显示列表标签`
- `feat(chat): 电脑处理期间逐步显示回复`
- `feat(chat): 电脑离线和处理中给出提示`
- `feat(relay): 设置页支持解绑和重新连接电脑`
- `feat(ui): 对话消息按 Markdown 渲染并加入代码块样式`
- `fix(relay): 手机未配置模型时发送原文`
- `fix(relay): 在同一条电脑对话里续聊`

### 2026-12-08

- `feat(campus): 重做课表卡片并接入教室定位`
- `fix(campus): 识别教务课表地点中的教室号`
- `feat(campus): 独立展示校园三维地图和楼层`
- `feat(campus): 细化校园地图楼体与楼层标注`
- `feat(campus): 支持楼层旋转和演示门牌定位`
- `feat(campus): 将地图视图入口移到底部并添加切换动画`
- `fix(campus): 补齐课表中缺失的演示门牌`

### 2026-12-01

- `feat(campus): 增加教务课表网页解析`
- `feat(campus): 增加教务登录与课表导入进度`

### 2026-11-27

- `docs(license): 标注 Mika 和 dsh-go 设计来源及上游许可证`
- `docs(release): 补充比赛版编译与使用说明`
- `fix(device): 恢复常规手机操控`

### 2026-11-25

- `fix(device): 移除悬浮球鼠标悬停高亮`
- `fix(agent): 修正展示任务的邮箱选择与倒计时启动`
- `fix(device): 修复系统设置首页误触发接管`
- `fix(agent): 按中英文界面浏览系统设置`
- `fix(device): 合并任务悬浮球并同时读取截图和控件`

### 2026-11-24

- `feat(llm): 默认使用 OpenAI Responses 流式协议`
- `feat(voice): 增加默认关闭的语音校准开关`
- `fix(chat): 优先显示校园看板原卡片和纯文本描述`

### 2026-11-23

- `feat(campus): 悬浮球截图支持识别待办`
- `fix(campus): 本地看板删除直接执行并可撤销`
- `fix(campus): 直接保存待办和日程改动并支持撤销`
- `test(device): 记录手机任务倒计时与撤销的真机验收`
- `feat(device): 更新任务标识并在安全校验后默认启动手机任务`
- `fix(ui): 让快捷悬浮球使用桌面图标`
- `fix(chat): 在对应消息内确认图片识别的看板改动`
- `feat(campus): 接通主页和聊天图片输入与校园看板`
- `feat(voice): 接入按需下载的 SenseVoice 本机转写`
- `feat(voice): 用截图同款浮层确认日程和待办`
- `fix(campus): 支持按日期和节次录入单次课程`
- `feat(campus): 扩展截图识别并接入主页语音路由`

### 2026-11-21

- `feat(device): 完成无障碍主屏控制与无线调试启动`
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
- `feat(device): 增加通用任务分阶段诊断与运行摘要`
- `fix(agent): 放宽动作回复解析并给出具体纠正原因`
- `fix(device): 剪贴板无法保全时默认覆盖并核验输入`
- `fix(device): 对齐语义点击目标并增强 WebView 剪贴板输入`
- `feat(agent): 接入规划执行核验与通用防循环恢复`
- `fix(llm): 仅在未收到模型输出时重试网络请求`
- `fix(agent): 增加有界动作后验并阻止未知结果重试`
- `fix(device): 增加动作超时与助手锁等待止损`
- `feat(agent): 补充控件资源ID、类名与父级上下文`
- `feat(agent): 跨帧变化时仅重定位唯一匹配控件`
- `fix(agent): 增加树帧效果分类与连续帧安静窗口`
- `fix(device): 限制设备调用等待并恢复失效助手连接`
- `fix(device): 主屏任务断线后仅恢复观察和启动`
- `test(eval): 扩展设置、笔记和地图只读回归`
- `test(eval): 覆盖YouTube和Instagram公开搜索只读流程`
- `fix(agent): 稳定动作后验并阻止完成后的重置循环`
- `fix(agent): 非提交输入核验失败后允许一次替代恢复`
- `fix(device): 虚拟屏断线后重建舞台并恢复任务`
- `fix(device): 识别小米浏览器系统标签并解析包名`
- `docs(agent): 明确搜索任务优先使用搜索入口而非内容卡片`
- `test(eval): 增加小米浏览器主屏与虚拟屏只读搜索`
- `test(eval): 完成小米浏览器虚拟屏五轮连续搜索回归`
- `feat(agent): 用结构化动作结果驱动后验与后续决策`
- `fix(agent): 保存动作未派发前禁止提前完成任务`
- `fix(device): 细分输入结果并区分助手排队超时`
- `fix(device): 先重定位过期目标再执行安全复核`
- `feat(device): 细分触摸结果并记录实际执行通道`
- `test(eval): 验证v62通道并记录计算器止损`
- `fix(device): 取消任务后作废助手代次并重建连接`
- `test(eval): 验证停止任务后的助手代次恢复`
- `docs(fix): 汇总通用控制修复并记录计算器搁置边界`
- `test(eval): 记录跨应用写入与v61真机回归`
- `test(eval): 复测社交搜索与连续虚拟屏计算`
- `test(eval): 记录通用控制真机回归与剩余边界`
- `docs(plan): 确认初赛范围与多 Agent 演进路线`
- `docs(device): 增加通用手机控制可靠性诊断与改造方案`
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
