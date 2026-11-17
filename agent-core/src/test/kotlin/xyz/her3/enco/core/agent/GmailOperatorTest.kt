package xyz.her3.enco.core.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.protocol.encoJson

class GmailOperatorTest {
    @Test
    fun retriesStalledResultScrollThreeTimesAfterGoingOverBudget() =
        runBlocking {
            val search = GmailControl(1, "搜索", GmailAction.SEARCH)
            val scroll = GmailControl(2, "向下滚动", GmailAction.SCROLL_FORWARD)
            val screens = ArrayDeque(listOf(GmailScreen(1, listOf(search), emptyList())))
            repeat(21) { index ->
                val row = GmailControl(1, "结果 $index", GmailAction.OPEN_MESSAGE, "收据 $index")
                screens += GmailScreen(index + 2L, listOf(row, scroll), emptyList(), hasMailResults = true)
            }
            val stalledPage = screens.last()
            repeat(4) { index ->
                screens += stalledPage.copy(id = 23L + index)
            }

            var scrolls = 0
            val result =
                GmailOperator().run(
                    goal = "搜索订单，只看邮件标题",
                    observe = { encoJson.encodeToString(screens.removeFirst()) },
                    execute = { _, target, _ ->
                        if (target == scroll.id) scrolls++
                        true
                    },
                    decide = { _, _ -> """{"action":"type","target":1,"text":"from:example.org"}""" },
                    answer = { _, input ->
                        assertTrue(input.contains("\"complete\":false"))
                        assertTrue(input.contains("\"row_count\":21"))
                        "核对了 21 封"
                    },
                    settle = {},
                )
            assertEquals(21 + 3, scrolls)
            assertTrue(screens.isEmpty())
            assertEquals(TaskResult.Finished(false, "核对了 21 封"), result)
        }

    @Test
    fun collectsTitleOnlyResultsPastTheSoftBudgetWithoutOpeningMail() =
        runBlocking {
            val search = GmailScreen(1, listOf(GmailControl(1, "搜索", GmailAction.SEARCH)), emptyList())
            val screens = ArrayDeque(listOf(search))
            repeat(22) { page ->
                val rows =
                    (page..page + 1).mapIndexed { index, number ->
                        GmailControl(index + 1, "结果 $number", GmailAction.OPEN_MESSAGE, "收据 $number")
                    }
                val scroll = if (page == 21) emptyList() else listOf(GmailControl(3, "向下滚动", GmailAction.SCROLL_FORWARD))
                val clipped = GmailControl(4, "裁切中的结果", GmailAction.OPEN_MESSAGE, "收据 22", listDate = "")
                val numeric = GmailControl(5, "数值标题 8392", GmailAction.OPEN_MESSAGE, "8392")
                screens += GmailScreen(page + 2L, rows + scroll + clipped + numeric, emptyList(), hasMailResults = true)
            }
            var actions = 0
            val result =
                GmailOperator().run(
                    goal = "搜索订单，只看邮件标题",
                    observe = { encoJson.encodeToString(screens.removeFirst()) },
                    execute = { _, target, query ->
                        assertEquals(if (actions++ == 0) 1 else 3, target)
                        if (target == 1) assertEquals("from:example.org", query)
                        true
                    },
                    decide = { _, input ->
                        assertTrue(input.contains("\"title_scan\":true"))
                        """{"action":"type","target":1,"text":"from:example.org"}"""
                    },
                    answer = { _, input ->
                        assertTrue(input.contains("\"complete\":true"))
                        assertTrue(input.contains("\"row_count\":24"))
                        assertTrue(input.contains("\"omitted_title_count\":1"))
                        assertFalse(input.contains("8392"))
                        assertTrue(input.contains("收据 22"))
                        "23 封收据"
                    },
                    settle = {},
                )
            assertEquals(22, actions)
            assertEquals(TaskResult.Finished(true, "23 封收据"), result)
        }

    @Test
    fun leavesRestoredConversationAndSearchesBeforeOpeningResult() =
        runBlocking {
            val back = GmailControl(1, "返回上一页", GmailAction.BACK)
            val search = GmailControl(1, "搜索邮件", GmailAction.SEARCH)
            val row = GmailControl(2, "例行通知", GmailAction.OPEN_MESSAGE, "例行通知")
            val restored =
                GmailScreen(
                    1,
                    listOf(back),
                    emptyList(),
                    inConversation = true,
                    messageBodies = listOf(GmailMessageBody("old", listOf("旧邮件"))),
                )
            val list = GmailScreen(2, listOf(search, row), emptyList(), hasMailResults = true)
            val opened =
                GmailScreen(
                    5,
                    listOf(back),
                    emptyList(),
                    subject = "例行通知",
                    inConversation = true,
                    messageBodies = listOf(GmailMessageBody("new", listOf("会议改到周五"))),
                )
            val screens = ArrayDeque(listOf(restored, list, list.copy(id = 3), list.copy(id = 4), opened))
            val replies =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":2}""",
                        """{"action":"type","target":1,"text":"from:example.org"}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"已读"}""",
                    ),
                )
            val actions = mutableListOf<Triple<Long, Int, String?>>()
            val result =
                GmailOperator().run(
                    goal = "搜索 example.org 发来的邮件并总结正文",
                    observe = { encoJson.encodeToString(screens.removeFirst()) },
                    execute = { id, target, query -> actions.add(Triple(id, target, query)) },
                    decide = { _, input ->
                        assertFalse(input.contains("旧邮件"))
                        if (replies.size >= 3) assertTrue(input.contains("\"search_pending\":true"))
                        replies.removeFirst()
                    },
                    answer = { _, input ->
                        assertFalse(input.contains("旧邮件"))
                        assertTrue(input.contains("会议改到周五"))
                        "会议改到周五"
                    },
                    settle = {},
                )
            assertEquals(listOf(Triple(1L, 1, null), Triple(3L, 1, "from:example.org"), Triple(4L, 2, null)), actions)
            assertEquals(TaskResult.Finished(true, "会议改到周五"), result)
        }

    @Test
    fun summaryRequiresActualSearchAndOpenedBody() =
        runBlocking {
            val row = GmailControl(1, "会话：示例发件人", GmailAction.OPEN_MESSAGE, subject = "会议通知")
            val search = GmailControl(1, "搜索邮件", GmailAction.SEARCH)
            val inbox = GmailScreen(1, listOf(row), listOf("会话摘要"), hasMailResults = true)
            val screens =
                ArrayDeque(
                    listOf(
                        inbox,
                        GmailScreen(2, listOf(search), emptyList()),
                        inbox.copy(id = 3),
                        inbox.copy(id = 4),
                        GmailScreen(
                            5,
                            emptyList(),
                            emptyList(),
                            messageBodies = listOf(GmailMessageBody("message", listOf("会议改到周五"))),
                            subject = "会议通知",
                        ),
                    ),
                )
            val answers =
                ArrayDeque(
                    listOf(
                        """{"action":"finish","success":true,"summary":"已完成"}""",
                        """{"action":"type","target":1,"text":"from:example.org"}""",
                        """{"action":"finish","success":true,"summary":"用标题应付"}""",
                        """{"action":"tap","target":1}""",
                        """{"action":"finish","success":true,"summary":"会议改到周五"}""",
                    ),
                )
            val actions = mutableListOf<Triple<Long, Int, String?>>()
            val result =
                GmailOperator().run(
                    goal = "找一下 example.org 发来的邮件，总结正文",
                    observe = { encoJson.encodeToString(screens.removeFirst()) },
                    execute = { id, target, query -> actions.add(Triple(id, target, query)) },
                    decide = { _, input ->
                        assertFalse(input.contains("会议改到周五"))
                        answers.removeFirst()
                    },
                    answer = { _, input ->
                        assertTrue(input.contains("会议改到周五"))
                        "会议改到周五"
                    },
                    settle = {},
                )
            assertEquals(listOf(Triple(2L, 1, "from:example.org"), Triple(4L, 1, null)), actions)
            assertEquals(TaskResult.Finished(true, "会议改到周五"), result)
        }

    @Test
    fun discardsPreviousMessageWhenOpeningAnotherBeforeAnswering() =
        runBlocking {
            val code = GmailControl(1, "登录验证", GmailAction.OPEN_MESSAGE, "登录验证")
            val offer = GmailControl(2, "Plus 试用到期", GmailAction.OPEN_MESSAGE, "Plus 试用到期")
            val list = GmailScreen(1, listOf(code, offer), listOf("搜索结果"), hasMailResults = true)

            fun message(
                frame: Long,
                subject: String,
                id: String,
                body: String,
            ) = GmailScreen(
                frame,
                emptyList(),
                listOf("subject_and_folder_view：$subject"),
                subject = subject,
                messageBodies = listOf(GmailMessageBody(id, listOf(body))),
            )
            val screens =
                ArrayDeque(
                    listOf(
                        list,
                        message(2, "登录验证", "old", "旧验证码邮件正文"),
                        list.copy(id = 3),
                        message(4, "登录验证", "old", "旧验证码邮件正文"),
                        message(5, "Plus 试用到期", "new", "免费试用即将到期"),
                    ),
                )
            val actions =
                ArrayDeque(
                    listOf(
                        """{"action":"tap","target":1}""",
                        """{"action":"wait","ms":700}""",
                        """{"action":"tap","target":2}""",
                        """{"action":"finish","success":true,"summary":"先前邮件"}""",
                        """{"action":"finish","success":true,"summary":"已读到正文"}""",
                    ),
                )
            val result =
                GmailOperator().run(
                    goal = "总结 Plus 试用邮件的正文",
                    observe = { encoJson.encodeToString(screens.removeFirst()) },
                    execute = { _, _, _ -> true },
                    decide = { _, input ->
                        assertFalse(input.contains("旧验证码邮件正文"))
                        assertFalse(input.contains("免费试用即将到期"))
                        actions.removeFirst()
                    },
                    answer = { _, input ->
                        assertFalse(input.contains("登录验证"))
                        assertTrue(input.contains("免费试用即将到期"))
                        "免费试用即将到期"
                    },
                    settle = {},
                )
            assertEquals(TaskResult.Finished(true, "免费试用即将到期"), result)
        }
}
