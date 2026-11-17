package xyz.her3.enco.core.agent

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.Action
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.api.ScreenElement
import xyz.her3.enco.core.api.Screenshot
import xyz.her3.enco.core.guard.AppActionDecision
import xyz.her3.enco.core.guard.AppActionGuard

class AppOperatorTest {
    @Test
    fun staysInApprovedAppsAndAsksBeforeSending() =
        runBlocking {
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"launch","app":"another.app"}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"tap","target":2}""",
                    ),
                )
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) = flowOf(replies.removeFirst())
                }
            val launched = mutableListOf<String>()
            val performed = mutableListOf<Action>()
            val reviewed = mutableListOf<Action>()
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
                    perform = { _, action, _ -> performed.add(action) },
                    confirm = { _, action ->
                        reviewed.add(action)
                        false
                    },
                    settle = {},
                )
            assertEquals(listOf(app), launched)
            assertEquals(listOf(Action.Tap(1)), performed)
            assertEquals(listOf(Action.Tap(2)), reviewed)
            assertEquals(TaskResult.Finished(false, "已取消此操作。"), result)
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
                    perform = { _, action, _ -> performed.add(action) },
                    confirm = { _, _ -> true },
                    settle = {},
                )

            assertEquals(listOf(Action.Tap(1), Action.Type(1, "jhhhhong.3")), performed)
            assertTrue(inputs[2].contains("不要再次点击"))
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
                    perform = { _, action, _ -> performed.add(action) },
                    confirm = { _, _ -> true },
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
                    perform = { _, action, _ -> performed.add(action) },
                    confirm = { _, _ -> true },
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
                    perform = { _, _, _ -> error("核验时不应执行动作") },
                    confirm = { _, _ -> error("核验时不应请求确认动作") },
                    settle = {},
                )

            assertEquals(TaskResult.Finished(false, reason), result)
            assertTrue(replies.isEmpty())
        }

    @Test
    fun leavesPaymentsAndCredentialsToTheUser() {
        val pay = Observation(1, listOf(ScreenElement(1, "Pay now", true, false, false)))
        assertEquals(AppActionDecision.TAKE_OVER, AppActionGuard.decide(pay, Action.Tap(1)))
        assertTrue(AppActionGuard.prohibited("帮我支付这笔订单"))
        assertTrue(AppActionGuard.prohibited("请填写验证码"))
    }

    @Test
    fun toolRequiresExplicitAppScope() {
        val raw = """{"kind":"app_control","apps":["IG"],"goal":"打开搜索页"}"""
        assertEquals(listOf("IG"), PhoneTaskTool.parse(PhoneTaskTool.NAME, raw)?.apps)
        val missingApps = """{"kind":"app_control","goal":"打开搜索页"}"""
        assertNull(PhoneTaskTool.parse(PhoneTaskTool.NAME, missingApps))
    }
}
