package xyz.her3.enco.core.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.IntRect
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.RawNode
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard

class AppOperatorTest {
    @Test
    fun gmailLatestRequestCannotReportSuccessFromExistingDraftWithoutReadingMail() =
        runBlocking {
            val app = "com.google.android.gm"
            val draft =
                Observation(
                    1,
                    listOf(ScreenElement(1, "Existing draft", false, false, false, canEdit = true)),
                    rawNodes =
                        listOf(
                            RawNode(listOf(0), IntRect(0, 0, 100, 20), resourceId = "$app:id/send"),
                            RawNode(listOf(1), IntRect(0, 20, 100, 100), text = "Existing draft", canEdit = true),
                        ),
                    packageName = app,
                )
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"Proposed reply"}""",
                        """{"action":"finish","success":true,"summary":"I read the latest message"}""",
                        """{"action":"finish","success":true,"summary":"I read the latest message"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "Read and reply to the latest Gmail message",
                    apps = mapOf(app to "Gmail"),
                    launch = { true },
                    observe = { draft },
                    perform = { _, _ -> error("不得把既有草稿改写为最新来信的回复") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "尚未读到原邮件正文，无法核实最新来信。"), result)
        }

    @Test
    fun gmailLatestRequestCanCompleteAfterObservingTheOriginalMessageBody() =
        runBlocking {
            val app = "com.google.android.gm"
            val mail =
                Observation(
                    1,
                    listOf(ScreenElement(1, "Please review the report", false, false, false)),
                    rawNodes =
                        listOf(
                            RawNode(listOf(0), IntRect(0, 0, 100, 100), resourceId = "$app:id/conversation_webview"),
                            RawNode(listOf(0, 1), IntRect(0, 20, 100, 100), text = "Please review the report"),
                        ),
                    packageName = app,
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf("""{"action":"finish","success":true,"summary":"Read the original email"}""")
                }

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "Read the latest Gmail message",
                    apps = mapOf(app to "Gmail"),
                    launch = { true },
                    observe = { mail },
                    perform = { _, _ -> error("只读取邮件") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "Read the original email"), result)
        }

    @Test
    fun staysInApprovedAppsAndSendsUnderTheTaskAuthorization() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"launch","app":"another.app"}""",
                        """{"action":"tap","target":1,"note":"已核对联系人"}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"已发送"}""",
                    ),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val launched = mutableListOf<String>()
            val performed = mutableListOf<Action>()
            val app = "com.instagram.android"
            val search = ScreenElement(1, "搜尋和探索", true, false, false)
            val send = ScreenElement(2, "傳送", true, false, false)
            val screen = Observation(1, listOf(search, send), packageName = app)
            val result =
                AppOperator(model).run(
                    goal = "在 Instagram 寻找联系人并发送消息",
                    apps = mapOf(app to "Instagram"),
                    launch = { launched.add(it) },
                    observe = { screen },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )
            assertEquals(listOf(app), launched)
            assertEquals(listOf(Action.Tap(1), Action.Tap(2)), performed)
            assertEquals(TaskResult.Finished(true, "已发送"), result)
            val nextInput =
                requests[2]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(nextInput.contains(""""working_notes":"已核对联系人""""))
        }

    @Test
    fun skipsRepeatedTapOnEditableFieldAndAsksForText() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"type","target":1,"text":"jhhhhong.3"}""",
                        """{"action":"finish","success":true,"summary":"已输入"}""",
                    ),
                )
            val inputs = mutableListOf<String>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(replies.removeFirst()).also {
                            inputs += messages.last().parts.toString()
                        }
                }
            val performed = mutableListOf<Action>()
            val app = "com.instagram.android"
            val search = ScreenElement(1, "搜尋", true, false, false, canEdit = true)
            val screen = Observation(1, listOf(search), packageName = app)

            val result =
                AppOperator(model).run(
                    goal = "搜索 jhhhhong.3",
                    apps = mapOf(app to "Instagram"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(listOf(Action.Tap(1), Action.Type(1, "jhhhhong.3")), performed)
            assertTrue(inputs[2].contains("不要再次点击"))
            assertEquals(TaskResult.Finished(true, "已输入"), result)
        }

    @Test
    fun skipsRepeatedClearWhenAnEditorAlreadyHasFocus() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"type","target":2,"text":"enco"}""",
                        """{"action":"finish","success":true,"summary":"已输入"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "清除", true, false, false),
                        ScreenElement(2, "搜索框", false, false, false, editPath = listOf(0), canEdit = true),
                    ),
                    rawNodes =
                        listOf(
                            RawNode(
                                nodePath = listOf(0),
                                bounds = IntRect(0, 0, 100, 100),
                                canEdit = true,
                                editPath = listOf(0),
                                focused = true,
                            ),
                        ),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(listOf(Action.Tap(1), Action.Type(2, "enco")), performed)
            assertEquals(TaskResult.Finished(true, "已输入"), result)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun allowsOneInputRecoveryAfterRepeatedContainerTaps() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"type","target":2,"text":"enco"}""",
                        """{"action":"finish","success":true,"summary":"已输入"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "搜索框容器", true, false, false),
                        ScreenElement(2, "搜索", false, false, false, canEdit = true),
                    ),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(listOf(Action.Tap(1), Action.Tap(1), Action.Tap(1), Action.Type(2, "enco")), performed)
            assertEquals(TaskResult.Finished(true, "已输入"), result)
        }

    @Test
    fun replansWithTheAttemptedControlAndTriesAnotherEntry() =
        runBlocking {
            val app = "test.app"
            val menu =
                Observation(
                    1,
                    listOf(ScreenElement(1, "搜索", true, false, false), ScreenElement(2, "探索", true, false, false)),
                    packageName = app,
                )
            val target = menu.copy(id = 2, elements = listOf(ScreenElement(1, "探索结果", false, false, false)))
            val frames = ArrayDeque(listOf(menu, menu, menu, target))
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"wait","ms":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"已打开探索结果"}""",
                    ),
                )
            val inputs = mutableListOf<String>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(replies.removeFirst()).also {
                            inputs +=
                                messages.last().parts.toString()
                        }
                }
            val performed = mutableListOf<Action>()
            val replans = mutableListOf<Int>()

            val result =
                AppOperator(model).run(
                    goal = "查找探索结果",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { frames.removeFirst() },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                    onReplan = { replans.add(it) },
                )

            assertEquals(listOf(3), replans)
            assertTrue(inputs[2].contains("\"last_target_data\":\"搜索\""))
            assertEquals(listOf(Action.Tap(1), Action.Tap(2)), performed)
            assertEquals(TaskResult.Finished(true, "已打开探索结果"), result)
        }

    @Test
    fun verifiesSentMessageOnStableScreenWithoutExecutingMoreActions() =
        runBlocking {
            val send = """{"action":"tap","target":2}"""
            val wait = """{"action":"wait","ms":1}"""
            val finish = """{"action":"finish","success":true,"summary":"已向小林发送你好。"}"""
            val replies = ArrayDeque(listOf(send, wait, wait, wait, send, finish))
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val app = "com.instagram.android"
            val sentScreen =
                Observation(
                    2,
                    listOf(ScreenElement(1, "小林", false, false, false)),
                    screenshot = Screenshot(byteArrayOf(1, 2, 3), 1, 1),
                    packageName = app,
                )
            val draftScreen =
                sentScreen.copy(
                    id = 1,
                    elements = sentScreen.elements + ScreenElement(2, "傳送", true, false, false),
                    screenshot = null,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model).run(
                    goal = "在 Instagram 给小林发送你好",
                    apps = mapOf(app to "Instagram"),
                    launch = { true },
                    observe = { if (performed.isEmpty()) draftScreen else sentScreen },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已向小林发送你好。"), result)
            assertEquals(listOf(Action.Tap(2)), performed)
            assertTrue(replies.isEmpty())
            val finalCheck = requests[4]
            assertTrue(
                finalCheck
                    .first()
                    .parts
                    .toString()
                    .contains("操作已结束"),
            )
            val input =
                finalCheck
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(input.contains("screen_before_change"))
            assertTrue(input.contains("傳送"))
            assertTrue(finalCheck.last().parts.any { it is LlmPart.Image })
        }

    @Test
    fun reportsUnverifiedResultWhenStableScreenOnlyShowsDraft() =
        runBlocking {
            val wait = """{"action":"wait","ms":1}"""
            val reason = "仍停留在草稿，无法确认已发送。"
            val replies = ArrayDeque(listOf(wait, wait, wait, """{"action":"finish","success":false,"summary":"$reason"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "com.instagram.android"
            val draft = ScreenElement(1, "你好", true, false, false, canEdit = true)

            val result =
                AppOperator(model).run(
                    goal = "在 Instagram 给小林发送你好",
                    apps = mapOf(app to "Instagram"),
                    launch = { true },
                    observe = { Observation(1, listOf(draft), packageName = app) },
                    perform = { _, _ -> error("核验时不应执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, reason), result)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun queueTimeoutIsNotExecutedInStructuredOutcome() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":true,"summary":"已重新观察"}""",
                    ),
                )
            val inputs = mutableListOf<String>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(replies.removeFirst()).also {
                            inputs +=
                                messages
                                    .last()
                                    .parts
                                    .filterIsInstance<LlmPart.Text>()
                                    .single()
                                    .text
                        }
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DEVICE_QUEUE_TIMEOUT },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已重新观察"), result)
            assertTrue(inputs[1].contains(""""dispatch":"NOT_EXECUTED""""))
            assertTrue(inputs[1].contains(""""cause":"TIMEOUT""""))
            assertTrue(inputs[1].contains("助手调用排队超时"))
        }

    @Test
    fun performFailureReasonReachesNextModelInputWithoutScreenDump() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":true,"summary":"已重新选择目标"}""",
                    ),
                )
            val inputs = mutableListOf<String>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(replies.removeFirst()).also {
                            inputs +=
                                messages
                                    .last()
                                    .parts
                                    .filterIsInstance<LlmPart.Text>()
                                    .single()
                                    .text
                        }
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(ScreenElement(1, "搜索", true, false, false)),
                    packageName = app,
                )

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.TARGET_CHANGED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已重新选择目标"), result)
            assertTrue(inputs[1].contains("动作目标已变化"))
            assertFalse(inputs[1].contains("Observation("))
        }

    @Test
    fun submitTypeSendsScreenshotWithTheNextChoice() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"福州天气","submit":true}""",
                        """{"action":"finish","success":true,"summary":"已提交搜索"}""",
                    ),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val performed = mutableListOf<Action>()
            val app = "com.android.chrome"
            val screen =
                Observation(
                    1,
                    listOf(ScreenElement(1, "搜索或输入网址", true, false, false, canEdit = true)),
                    screenshot = Screenshot(byteArrayOf(1, 2, 3), 1, 1),
                    packageName = app,
                )

            val result =
                AppOperator(model).run(
                    goal = "搜索福州天气",
                    apps = mapOf(app to "Chrome"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed.add(action)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已提交搜索"), result)
            assertEquals(listOf(Action.Type(1, "福州天气", submit = true)), performed)
            assertEquals(2, requests.size)
            assertFalse(requests[0].last().parts.any { it is LlmPart.Image })
            assertTrue(requests[1].last().parts.any { it is LlmPart.Image })
        }

    @Test
    fun tapSendsScreenshotWithTheNextChoice() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"看到结果"}"""))
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(ScreenElement(1, "等於", true, false, false)),
                    screenshot = Screenshot(byteArrayOf(1, 2, 3), 1, 1),
                    packageName = app,
                )

            val result =
                AppOperator(model).run(
                    goal = "确认计算结果",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "看到结果"), result)
            assertEquals(2, requests.size)
            assertFalse(requests[0].last().parts.any { it is LlmPart.Image })
            assertTrue(requests[1].last().parts.any { it is LlmPart.Image })
        }

    @Test
    fun explainsHowToSelectAVisibleSettingsRowWithoutAClickableNode() =
        runBlocking {
            val inputs = mutableListOf<String>()
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","x":500,"y":280}""",
                        """{"action":"finish","success":true,"summary":"已打开显示设置"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(
                            replies.removeFirst(),
                        ).also {
                            inputs +=
                                messages
                                    .last()
                                    .parts
                                    .filterIsInstance<LlmPart.Text>()
                                    .single()
                                    .text
                        }
                }
            val app = "com.android.settings"
            val screen =
                Observation(
                    1,
                    listOf(ScreenElement(1, "Display", false, false, false, bounds = IntRect(190, 250, 800, 320))),
                    screenshot = Screenshot(byteArrayOf(1, 2, 3), 1, 1),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, alwaysIncludeScreenshot = true).run(
                    goal = "打开显示设置",
                    apps = mapOf(app to "Settings"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已打开显示设置"), result)
            assertEquals(listOf(Action.TapAt(500, 280)), performed)
            assertTrue(inputs[1].contains("tap=false"))
            assertTrue(inputs[1].contains("根据截图使用 x、y 点按"))
        }

    @Test
    fun firstChoiceCanReadScreenshotAndLabeledElementsTogether() =
        runBlocking {
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf("""{"action":"take_over"}""").also { requests.add(messages) }
                }
            val app = "test.mail"
            val screen =
                Observation(
                    1,
                    listOf("收件人", "主题", "正文", "发送", "附加文件", "更多选项").mapIndexed { index, label ->
                        ScreenElement(index + 1, label, canTap = true, canScrollForward = false, canScrollBackward = false)
                    },
                    screenshot = Screenshot(byteArrayOf(1, 2, 3), 1, 1),
                    packageName = app,
                )

            val result =
                AppOperator(model, preferText = true, alwaysIncludeScreenshot = true).run(
                    goal = "检查邮件草稿",
                    apps = mapOf(app to "邮件"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> error("接管时不执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.TakeOver, result)
            val parts = requests.single().last().parts
            assertTrue(
                parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
                    .contains("发送"),
            )
            assertTrue(parts.any { it is LlmPart.Image })
        }

    @Test
    fun recoversWithFreshObservationAfterOneProtocolFailureRound() =
        runBlocking {
            val replies =
                ArrayDeque(
                    List(3) { "<system>Turn</system>" } +
                        listOf("""{"action":"finish","success":true,"summary":"已恢复"}"""),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)
            var observations = 0

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        screen
                    },
                    perform = { _, _ -> error("协议失败时不应执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已恢复"), result)
            assertEquals(2, observations)
            assertEquals(4, requests.size)
            assertTrue(replies.isEmpty())
            val correction =
                requests[1]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(correction.contains("不要输出思考过程"))
            assertTrue(correction.contains("<system>"))
            assertTrue(correction.contains("多个步骤"))
            val nextInput =
                requests[3]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(nextInput.contains("已重新观察画面"))
        }

    @Test
    fun recoversWhenModelReplyExceedsLengthLimit() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        "x".repeat(8193),
                        """{"action":"finish","success":true,"summary":"已核对并完成"}""",
                    ),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> error("超长回复纠正期间不应执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已核对并完成"), result)
            val correction =
                requests[1]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(correction.contains("8192"))
        }

    @Test
    fun failsAfterTwoConsecutiveProtocolFailureRounds() =
        runBlocking {
            val replies = ArrayDeque(List(6) { "<system>Turn</system>" })
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)
            var observations = 0

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        screen
                    },
                    perform = { _, _ -> error("协议失败时不应执行动作") },
                    settle = {},
                )

            assertEquals(TaskResult.InvalidReply, result)
            assertEquals(2, observations)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun plannerProvidesSubgoalsAndEvidenceToOperator() =
        runBlocking {
            val plan = """{"subgoals":[{"goal":"搜索 enco","evidence":"结果页可见 enco"}]}"""
            val replies = ArrayDeque(listOf(plan, """{"action":"finish","success":true,"summary":"完成"}"""))
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests += messages }
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model, planner = AppPlanner(model)).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "完成"), result)
            val operatorInput =
                requests[1]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(operatorInput.contains(""""plan":{"subgoals""""))
            assertTrue(operatorInput.contains("结果页可见 enco"))
        }

    @Test
    fun independentReflectorDecidesTheFinalResult() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"finish","success":true,"summary":"执行者认为完成"}""",
                        """{"action":"finish","success":false,"summary":"没有完成证据"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "没有完成证据"), result)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun newReadOnlyResultStopsFurtherActionsWhenIndependentCheckCompletes() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"独立核验结果正确"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val initial =
                Observation(
                    1,
                    listOf(ScreenElement(1, "等於", true, false, false), ScreenElement(2, "等待计算", false, false, false)),
                    packageName = app,
                )
            val completed =
                Observation(
                    2,
                    listOf(
                        ScreenElement(1, "等於", true, false, false),
                        ScreenElement(2, "清除", true, false, false),
                        ScreenElement(3, "结果=25", false, false, false),
                    ),
                    packageName = app,
                )
            val frames = ArrayDeque(listOf(initial, completed))
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, events::add, verifyFinish = true).run(
                    goal = "计算 12+13 并确认结果为 25",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { frames.removeFirst() },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "独立核验结果正确"), result)
            assertEquals(listOf(Action.Tap(1)), performed)
            assertTrue(events.any { it.stage == "completion_check" && it.outcome == "complete" })
            assertTrue(replies.isEmpty())
        }

    @Test
    fun pendingSaveActionRunsEvenWhenIndependentCheckCompletesEarly() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"误把编辑页当成已保存"}""",
                        """{"action":"finish","success":true,"summary":"保存后结束"}""",
                        """{"action":"finish","success":true,"summary":"列表中已保存"}""",
                    ),
                )
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val initial =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "标题", true, false, false, canEdit = true),
                        ScreenElement(2, "完成编辑", true, false, false),
                        ScreenElement(3, "尚未填写", false, false, false),
                    ),
                    packageName = app,
                )
            val edited =
                Observation(
                    2,
                    listOf(
                        ScreenElement(1, "福州天气97", true, false, false, canEdit = true),
                        ScreenElement(2, "完成编辑", true, false, false),
                        ScreenElement(3, "0字", false, false, false),
                    ),
                    packageName = app,
                )
            val saved =
                Observation(
                    3,
                    listOf(ScreenElement(1, "福州天气97", true, false, false)),
                    packageName = app,
                )
            val frames = ArrayDeque(listOf(initial, edited, saved))
            val performed = mutableListOf<Action>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }

            val result =
                AppOperator(model, events::add, verifyFinish = true).run(
                    goal = "创建标题为福州天气97的空正文笔记并保存",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { frames.removeFirst() },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "列表中已保存"), result)
            assertEquals(listOf(Action.Tap(1), Action.Tap(2)), performed)
            assertTrue(events.any { it.stage == "completion_check" && it.outcome == "action_required" })
            assertTrue(replies.isEmpty())
        }

    @Test
    fun incompleteIndependentCheckAllowsWorkToContinue() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":false,"summary":"目标还未完成"}""",
                        """{"action":"finish","success":true,"summary":"执行者继续完成"}""",
                        """{"action":"finish","success":true,"summary":"最终核验完成"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val initial =
                Observation(
                    1,
                    listOf(ScreenElement(1, "等於", true, false, false), ScreenElement(2, "等待计算", false, false, false)),
                    packageName = app,
                )
            val current =
                Observation(
                    2,
                    listOf(
                        ScreenElement(1, "等於", true, false, false),
                        ScreenElement(2, "清除", true, false, false),
                        ScreenElement(3, "结果=1", false, false, false),
                    ),
                    packageName = app,
                )
            val frames = ArrayDeque(listOf(initial, current))
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, events::add, verifyFinish = true).run(
                    goal = "计算 12+13 并确认结果为 25",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { if (frames.isEmpty()) current else frames.removeFirst() },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "最终核验完成"), result)
            assertEquals(listOf(Action.Tap(1), Action.Tap(2)), performed)
            assertTrue(events.any { it.stage == "completion_check" && it.outcome == "incomplete" })
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedResetLoopSkipsThirdClearAndAllowsTargetInput() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":2}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":true,"summary":"已继续输入"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            var observations = 0
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, events::add).run(
                    goal = "输入目标内容",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        Observation(
                            observations.toLong(),
                            listOf(
                                ScreenElement(1, "1", true, false, false),
                                ScreenElement(2, "清除", true, false, false),
                                ScreenElement(3, "状态$observations", false, false, false),
                            ),
                            packageName = app,
                        )
                    },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已继续输入"), result)
            assertEquals(listOf(Action.Tap(2), Action.Tap(2), Action.Tap(1), Action.Tap(1)), performed)
            assertTrue(events.any { it.stage == "progress" && it.outcome == "reset_loop" })
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedEditableFocusTapsAreNotTreatedAsSideEffects() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":false,"summary":"搜索结果尚未出现"}""",
                        """{"action":"type","target":1,"text":"enco"}""",
                        """{"action":"finish","success":true,"summary":"执行者完成"}""",
                        """{"action":"finish","success":true,"summary":"已核验搜索结果"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            var observations = 0
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        Observation(
                            observations.toLong(),
                            listOf(
                                ScreenElement(1, "搜索框", true, false, false, canEdit = true),
                                ScreenElement(2, "状态$observations", false, false, false),
                            ),
                            packageName = app,
                        )
                    },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已核验搜索结果"), result)
            assertEquals(listOf(Action.Tap(1), Action.Tap(1), Action.Type(1, "enco")), performed)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedTextInputVerifiesExistingResultBeforeExecutingAgain() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"enco"}""",
                        """{"action":"type","target":1,"text":"enco"}""",
                        """{"action":"finish","success":true,"summary":"目标文字已存在"}""",
                    ),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests += messages }
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(ScreenElement(1, "标题", true, false, false, canEdit = true)),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "新建标题为 enco 的笔记",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "目标文字已存在"), result)
            assertEquals(listOf(Action.Type(1, "enco")), performed)
            assertTrue(replies.isEmpty())
            val verificationInput =
                requests
                    .last()
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(verificationInput.contains("evidence_history"))
        }

    @Test
    fun failedNonSubmitVerificationAllowsAlternativeWithoutRepeatingInput() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"enco"}""",
                        """{"action":"type","target":1,"text":"enco"}""",
                        """{"action":"finish","success":false,"summary":"业务状态尚未更新"}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"按钮路径完成"}""",
                        """{"action":"finish","success":true,"summary":"按钮路径已核验"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "标题", true, false, false, canEdit = true),
                        ScreenElement(2, "保存", true, false, false),
                    ),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, events::add, verifyFinish = true).run(
                    goal = "新建标题为 enco 的笔记",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "按钮路径已核验"), result)
            assertEquals(listOf(Action.Type(1, "enco"), Action.Tap(2)), performed)
            assertTrue(events.any { it.stage == "progress" && it.outcome == "non_submit_input_recovery" })
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedInputPreparationStopsBeforeThirdTap() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":false,"summary":"停止重复聚焦"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "地址栏", true, false, false, canEdit = true),
                        ScreenElement(2, "页面搜索框", true, false, false, canEdit = true),
                    ),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "停止重复聚焦"), result)
            assertEquals(listOf(Action.Tap(1), Action.Tap(2)), performed)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun forcedInputRecoveryAllowsTypeButNotAnotherFocusTap() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"type","target":2,"text":"enco","submit":true}""",
                        """{"action":"finish","success":true,"summary":"执行者完成"}""",
                        """{"action":"finish","success":true,"summary":"已核验"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(1, "地址栏", true, false, false, canEdit = true),
                        ScreenElement(2, "页面搜索框", true, false, false, canEdit = true),
                    ),
                    packageName = app,
                )
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "搜索 enco",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已核验"), result)
            assertEquals(listOf(Action.Tap(1), Action.Tap(2), Action.Type(2, "enco", submit = true)), performed)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedSearchSubmissionsStopBeforeThirdSearch() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"one","submit":true}""",
                        """{"action":"type","target":1,"text":"two","submit":true}""",
                        """{"action":"type","target":1,"text":"three","submit":true}""",
                        """{"action":"finish","success":false,"summary":"停止连续重搜"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            var observations = 0
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "查找目标内容",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        Observation(
                            observations.toLong(),
                            listOf(
                                ScreenElement(1, "搜索框", true, false, false, canEdit = true),
                                ScreenElement(2, "结果$observations", false, false, false),
                            ),
                            packageName = app,
                        )
                    },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "停止连续重搜"), result)
            assertEquals(listOf(Action.Type(1, "one", submit = true), Action.Type(1, "two", submit = true)), performed)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun immediateReturnIsDampedSoCurrentAppCanMakeProgress() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"launch","app":"b.app"}""",
                        """{"action":"launch","app":"a.app"}""",
                        """{"action":"type","target":1,"text":"已完成"}""",
                        """{"action":"launch","app":"a.app"}""",
                        """{"action":"finish","success":true,"summary":"执行者完成"}""",
                        """{"action":"finish","success":true,"summary":"已核验"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val apps = mapOf("a.app" to "A", "b.app" to "B")
            var active = "a.app"
            val launches = mutableListOf<String>()
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "在 B 写入内容后返回 A",
                    apps = apps,
                    launch = {
                        launches += it
                        active = it
                        true
                    },
                    observe = {
                        Observation(
                            1,
                            listOf(ScreenElement(1, "正文", false, false, false, canEdit = true)),
                            packageName = active,
                        )
                    },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "已核验"), result)
            assertEquals(listOf("a.app", "b.app", "a.app"), launches)
            assertEquals(listOf(Action.Type(1, "已完成")), performed)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun repeatedCrossAppSwitchingStopsForVerification() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"launch","app":"b.app"}""",
                        """{"action":"wait","ms":1}""",
                        """{"action":"launch","app":"a.app"}""",
                        """{"action":"wait","ms":1}""",
                        """{"action":"launch","app":"b.app"}""",
                        """{"action":"wait","ms":1}""",
                        """{"action":"launch","app":"a.app"}""",
                        """{"action":"wait","ms":1}""",
                        """{"action":"launch","app":"b.app"}""",
                        """{"action":"finish","success":false,"summary":"停止重复切换"}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val apps = mapOf("a.app" to "A", "b.app" to "B")
            var active = "a.app"
            val launches = mutableListOf<String>()

            val result =
                AppOperator(model, verifyFinish = true).run(
                    goal = "在两个应用间核对信息",
                    apps = apps,
                    launch = {
                        launches += it
                        active = it
                        true
                    },
                    observe = {
                        Observation(1, listOf(ScreenElement(1, "内容", false, false, false)), packageName = active)
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "停止重复切换"), result)
            assertEquals(listOf("a.app", "b.app", "a.app", "b.app", "a.app"), launches)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun boundedPostActionObservationWaitsForSlowPageWithoutRepeatingTap() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"加载完成"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val frames =
                ArrayDeque(
                    listOf(
                        Observation(
                            1,
                            listOf(ScreenElement(1, "搜索", true, false, false), ScreenElement(2, "加载中", false, false, false)),
                            packageName = app,
                        ),
                        Observation(
                            2,
                            listOf(ScreenElement(1, "搜索", true, false, false), ScreenElement(2, "加载中", false, false, false)),
                            packageName = app,
                        ),
                        Observation(
                            3,
                            listOf(ScreenElement(1, "搜索", true, false, false), ScreenElement(2, "结果", false, false, false)),
                            packageName = app,
                        ),
                        Observation(
                            4,
                            listOf(ScreenElement(1, "搜索", true, false, false), ScreenElement(2, "结果", false, false, false)),
                            packageName = app,
                        ),
                    ),
                )
            val performed = mutableListOf<Action>()
            var settlements = 0

            val result =
                AppOperator(model, postActionPolls = 3).run(
                    goal = "打开搜索结果",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { frames.removeFirst() },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = { settlements++ },
                )

            assertEquals(TaskResult.Finished(true, "加载完成"), result)
            assertEquals(listOf(Action.Tap(1)), performed)
            assertEquals(4, settlements)
            assertTrue(frames.isEmpty())
        }

    @Test
    fun treeChangeWaitsForStableResultBeforeContinuing() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"结果稳定"}"""))
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"

            fun screen(
                id: Long,
                status: String,
            ) = Observation(
                id,
                listOf(
                    ScreenElement(1, "等於", true, false, false),
                    ScreenElement(2, status, false, false, false),
                ),
                packageName = app,
            )
            val frames = ArrayDeque(listOf(screen(1, "1+2"), screen(2, "计算中"), screen(3, "结果=3"), screen(4, "结果=3")))
            var observations = 0

            val result =
                AppOperator(model, events::add, postActionPolls = 3).run(
                    goal = "计算并确认结果",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        frames.removeFirst()
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                    actionChannel = { "semantic_node" },
                )

            assertEquals(TaskResult.Finished(true, "结果稳定"), result)
            assertEquals(4, observations)
            assertEquals(
                listOf("tree_changed", "tree_unstable", "tree_stable"),
                events.filter { it.stage == "post_action" }.map { it.outcome },
            )
            val nextInput =
                requests[1]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(nextInput.contains("结果=3"))
            assertFalse(nextInput.contains("计算中"))
            assertTrue(nextInput.contains(""""last_action_outcome"""))
            assertTrue(nextInput.contains(""""dispatch":"DISPATCHED""""))
            assertTrue(nextInput.contains(""""effect":"LOCAL_CHANGE""""))
            assertTrue(nextInput.contains(""""cause":"NONE""""))
            assertTrue(nextInput.contains(""""action":"Tap""""))
            assertTrue(nextInput.contains(""""channel":"semantic_node""""))
            assertTrue(nextInput.contains(""""before_snapshot_id":1"""))
            assertTrue(nextInput.contains(""""after_snapshot_id":4"""))
            assertTrue(
                events.any {
                    it.stage == "action_outcome" && it.outcome == "LOCAL_CHANGE" && it.detail?.contains("channel=semantic_node") == true
                },
            )
        }

    @Test
    fun boundedPostActionObservationStopsPollingWhenScreenDoesNotChange() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"已核对"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)
            var observations = 0
            var settlements = 0

            val result =
                AppOperator(model, postActionPolls = 3).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        screen
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = { settlements++ },
                )

            assertEquals(TaskResult.Finished(true, "已核对"), result)
            assertEquals(4, observations)
            assertEquals(4, settlements)
        }

    @Test
    fun frameOnlyChangeWaitsForAStableFrameBeforeContinuing() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"画面稳定"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"

            fun frame(
                id: Long,
                value: Int,
            ) = Observation(
                id,
                listOf(ScreenElement(1, "搜索", true, false, false)),
                packageName = app,
                screenshot = Screenshot(byteArrayOf(value.toByte()), 1, 1),
            )
            val frames = ArrayDeque(listOf(frame(1, 1), frame(2, 2), frame(3, 2)))
            var observations = 0

            val result =
                AppOperator(model, events::add, postActionPolls = 3).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        frames.removeFirst()
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "画面稳定"), result)
            assertEquals(3, observations)
            assertEquals(
                listOf("frame_changed", "frame_stable"),
                events.filter { it.stage == "post_action" }.map { it.outcome },
            )
        }

    @Test
    fun continuousAnimationReturnsLatestFrameWithinPollingBound() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"有界返回"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"

            fun frame(
                id: Long,
                value: Int,
            ) = Observation(
                id,
                listOf(ScreenElement(1, "搜索", true, false, false)),
                packageName = app,
                screenshot = Screenshot(byteArrayOf(value.toByte()), 1, 1),
            )
            val frames = ArrayDeque(listOf(frame(1, 1), frame(2, 2), frame(3, 3), frame(4, 4)))
            var observations = 0

            val result =
                AppOperator(model, events::add, postActionPolls = 3).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        frames.removeFirst()
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "有界返回"), result)
            assertEquals(4, observations)
            assertTrue(frames.isEmpty())
            assertEquals(
                listOf("frame_changed", "frame_unstable", "frame_unstable"),
                events.filter { it.stage == "post_action" }.map { it.outcome },
            )
        }

    @Test
    fun unknownOutcomeNeverRepeatsTheSameSubmitAction() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"type","target":1,"text":"目标","submit":true}""",
                        """{"action":"type","target":1,"text":"目标","submit":true}""",
                        """{"action":"finish","success":false,"summary":"只派发一次，结果仍未知"}""",
                    ),
                )
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst()).also { requests.add(messages) }
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索框", true, false, false, canEdit = true)), packageName = app)
            val performed = mutableListOf<Action>()

            val result =
                AppOperator(model, events::add, verifyFinish = true, postActionPolls = 3).run(
                    goal = "搜索目标",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DEVICE_UNKNOWN
                    },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, "只派发一次，结果仍未知"), result)
            assertEquals(1, performed.size)
            assertTrue(replies.isEmpty())
            assertTrue(events.any { it.stage == "progress" && it.outcome == "unknown_repeat" })
            assertTrue(events.any { it.stage == "post_action" })
            val nextInput =
                requests[1]
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(nextInput.contains(""""dispatch":"UNKNOWN""""))
            assertTrue(nextInput.contains(""""effect":"NO_EFFECT""""))
            assertTrue(nextInput.contains(""""cause":"OUTCOME_UNKNOWN""""))
            assertTrue(events.any { it.stage == "action_outcome" && it.outcome == "NO_EFFECT" })
        }

    @Test
    fun deviceTimeoutStopsTaskWithoutAnotherModelRequest() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model, events::add, actionTimeoutMs = 10).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ ->
                        delay(100)
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.DeviceTimeout, result)
            assertTrue(replies.isEmpty())
            assertTrue(events.any { it.stage == "device" && it.outcome == "DEVICE_TIMEOUT" })
            assertTrue(events.any { it.stage == "progress" && it.outcome == "device_timeout" })
        }

    @Test
    fun launchTimeoutStopsBeforeAnyObservation() =
        runBlocking {
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf("""{"action":"finish","success":true,"summary":"不应继续"}""")
                }
            var observations = 0

            val result =
                AppOperator(model, actionTimeoutMs = 10).run(
                    goal = "打开搜索",
                    apps = mapOf("test.app" to "测试应用"),
                    launch = {
                        delay(100)
                        true
                    },
                    observe = {
                        observations++
                        null
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.DeviceTimeout, result)
            assertEquals(0, observations)
        }

    @Test
    fun observationTimeoutStopsInsteadOfRetryingForever() =
        runBlocking {
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf("""{"action":"finish","success":true,"summary":"不应继续"}""")
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            var observations = 0

            val result =
                AppOperator(model, events::add, actionTimeoutMs = 10).run(
                    goal = "打开搜索",
                    apps = mapOf("test.app" to "测试应用"),
                    launch = { true },
                    observe = {
                        observations++
                        delay(100)
                        null
                    },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.DeviceTimeout, result)
            assertEquals(1, observations)
            assertTrue(events.any { it.stage == "observe" && it.outcome == "timeout" })
        }

    @Test
    fun postActionObservationTimeoutDoesNotRepeatDispatchedAction() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"不应重发"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)
            val performed = mutableListOf<Action>()
            var observations = 0

            val result =
                AppOperator(model, events::add, postActionPolls = 3, actionTimeoutMs = 10).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = {
                        if (observations++ == 0) {
                            screen
                        } else {
                            delay(100)
                            screen
                        }
                    },
                    perform = { _, action ->
                        performed += action
                        AppPerformResult.DISPATCHED
                    },
                    settle = {},
                )

            assertEquals(TaskResult.DeviceTimeout, result)
            assertEquals(listOf<Action>(Action.Tap(1)), performed)
            assertEquals(1, replies.size)
            assertTrue(events.any { it.stage == "post_action" && it.outcome == "timeout" })
        }

    @Test
    fun sendsElementClassResourceAndContextToModel() =
        runBlocking {
            val requests = mutableListOf<List<LlmMessage>>()
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf("""{"action":"finish","success":true,"summary":"完成"}""").also { requests += messages }
                }
            val app = "test.app"
            val screen =
                Observation(
                    1,
                    listOf(
                        ScreenElement(
                            1,
                            "搜索",
                            true,
                            false,
                            false,
                            className = "android.widget.TextView",
                            resourceId = "app:id/search",
                            contextLabel = "首页工具栏",
                        ),
                    ),
                    packageName = app,
                )

            val result =
                AppOperator(model).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "完成"), result)
            val input =
                requests
                    .single()
                    .last()
                    .parts
                    .filterIsInstance<LlmPart.Text>()
                    .single()
                    .text
            assertTrue(input.contains("android.widget.TextView"))
            assertTrue(input.contains("app:id/search"))
            assertTrue(input.contains("首页工具栏"))
        }

    @Test
    fun reportsStructuredStagesWithoutModelReplyContents() =
        runBlocking {
            val replies = ArrayDeque(listOf("""{"action":"tap","target":1}""", """{"action":"finish","success":true,"summary":"完成"}"""))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val events = mutableListOf<TaskDiagnosticEvent>()
            val app = "test.app"
            val screen = Observation(1, listOf(ScreenElement(1, "搜索", true, false, false)), packageName = app)

            val result =
                AppOperator(model, events::add).run(
                    goal = "打开搜索",
                    apps = mapOf(app to "测试应用"),
                    launch = { true },
                    observe = { screen },
                    perform = { _, _ -> AppPerformResult.DISPATCHED },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(true, "完成"), result)
            assertTrue(events.any { it.stage == "observe" && it.outcome == "ok" })
            assertTrue(events.any { it.stage == "model" && it.outcome == "first_chunk" })
            assertTrue(events.any { it.stage == "model" && it.outcome == "end" })
            assertTrue(events.any { it.stage == "parse" && it.outcome == "valid" })
            assertTrue(events.any { it.stage == "guard" && it.outcome == "ALLOW" })
            assertTrue(events.any { it.stage == "device" && it.outcome == "DISPATCHED" })
            assertTrue(events.none { it.detail?.contains("action") == true })
        }

    @Test
    fun runSummaryAggregatesPhaseDurationsOutcomesAndEndReason() {
        val diagnostics = TaskRunDiagnostics()
        diagnostics.record(TaskDiagnosticEvent(1, "model", "first_chunk", 20))
        diagnostics.record(TaskDiagnosticEvent(1, "model", "end", 35))
        diagnostics.record(TaskDiagnosticEvent(1, "parse", "invalid", 2, "reply_length=17"))

        val summary =
            diagnostics.summary(
                runId = "run-1",
                goal = "打开搜索",
                apps = mapOf("test.app" to "测试应用"),
                stage = "MAIN",
                steps = 1,
                totalMillis = 80,
                endReason = "InvalidReply",
                lastAction = "Tap",
            )

        assertTrue(summary.contains(""""run_id":"run-1""""))
        assertTrue(summary.contains(""""model":35"""))
        assertTrue(summary.contains(""""invalid":1"""))
        assertTrue(summary.contains(""""end_reason":"InvalidReply""""))
        assertTrue(summary.contains(""""last_action":"Tap""""))
        assertFalse(summary.contains("reply_length"))
    }

    @Test
    fun leavesPaymentsAndCredentialsToTheUser() {
        val pay = Observation(1, listOf(ScreenElement(1, "Pay now", true, false, false)))
        assertEquals(AppActionDecision.TAKE_OVER, AppActionGuard.decide(pay, Action.Tap(1)))
        assertTrue(AppActionGuard.prohibited("帮我支付这笔订单"))
        assertTrue(AppActionGuard.prohibited("请填写验证码"))
    }

    @Test
    fun mailboxWithSearchAndVerificationMessageDoesNotBlockOpeningComposer() {
        val screen =
            Observation(
                1,
                listOf(
                    ScreenElement(1, "搜尋郵件", true, false, false, canEdit = true),
                    ScreenElement(2, "你的登入驗證碼", true, false, false),
                    ScreenElement(3, "驗證碼", true, false, false),
                    ScreenElement(4, "撰寫", true, false, false),
                ),
            )

        assertEquals(AppActionDecision.ALLOW, AppActionGuard.decide(screen, Action.Tap(4)))
    }

    @Test
    fun standaloneCredentialFieldLabelStillRequiresTakeover() {
        val screen =
            Observation(
                1,
                listOf(
                    ScreenElement(1, "請輸入驗證碼：", false, false, false),
                    ScreenElement(2, "EditText", true, false, false, canEdit = true),
                ),
            )

        assertTrue(AppActionGuard.protectedScreen(screen))
    }

    @Test
    fun toolRequiresExplicitAppScope() {
        val raw = """{"apps":["IG"],"goal":"打开搜索页"}"""
        assertEquals(listOf("IG"), PhoneTaskTool.parse(PhoneTaskTool.NAME, raw)?.apps)
        val missingApps = """{"goal":"打开搜索页"}"""
        assertNull(PhoneTaskTool.parse(PhoneTaskTool.NAME, missingApps))
    }
}
