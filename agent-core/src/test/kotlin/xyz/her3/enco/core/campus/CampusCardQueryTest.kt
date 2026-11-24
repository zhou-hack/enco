package xyz.her3.enco.core.campus

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

class CampusCardQueryTest {
    private val now = ZonedDateTime.parse("2026-11-23T11:00:00+08:00[Asia/Taipei]")
    private val cards =
        listOf(
            CampusCard("parcel", "中通快递", content = CampusCardContent.Parcel(pickupCode = "007-03")),
            CampusCard("lecture", "校园讲座", date = "2026-11-23", content = CampusCardContent.CalendarEvent()),
            CampusCard("task", "实验报告", date = "2026-11-24"),
            CampusCard("course", "工程识图", content = CampusCardContent.Course(1, "08:00", "09:45", "B304")),
            CampusCard("chart", "阅读进度", content = CampusCardContent.Goal(5.0, 10.0)),
        )

    @Test
    fun `聊天查询只接受已声明的栏目`() {
        for (scope in CampusCardScope.entries) {
            assertEquals(listOf(scope), CampusCardTool.parseQueryScopes("""{"scopes":["${scope.name.lowercase()}"]}"""))
        }
        val invalid = listOf("{}", "[]", "{", """{"scopes":[]}""", """{"scopes":["files"]}""", """{"scopes":["board","task"]}""")
        for (arguments in invalid) {
            assertNull(CampusCardTool.parseQueryScopes(arguments))
        }
    }

    @Test
    fun `直接列出请求只选明确点名的栏目`() {
        val requested = listOf(CampusCardScope.TASK, CampusCardScope.SCHEDULE, CampusCardScope.PARCEL)
        assertEquals(requested, CampusCardTool.directQueryScopes("我的待办日程和快递"))
        assertEquals(requested, CampusCardTool.directQueryScopes("帮我看看我的代办、日程和快递？"))
        assertEquals(requested, CampusCardTool.parseQueryScopes("""{"scopes":["task","schedule","parcel"]}"""))
        for (request in listOf("微信的待办", "添加待办", "把快递改到明天", "还有哪些日程", "看一下今天的课表")) {
            assertTrue(CampusCardTool.directQueryScopes(request).isEmpty())
        }
    }

    @Test
    fun `追问附带上轮指代并读取最新的对应栏目`() =
        runBlocking {
            val completed = cards[2].copy(completed = true)
            val currentCards = cards.toMutableList().apply { set(2, completed) }
            val model = FakeLlmClient("""{"answer":"实验报告已完成","card_ids":["task"]}""")
            val query = CampusCardQuery(model)
            assertEquals(
                CampusCardQueryResult("实验报告已完成", listOf("task")),
                query.answerWithCards("现在做完了吗", listOf(CampusCardScope.TASK), currentCards, now, "还有什么待办", "实验报告还没做"),
            )
            val input =
                encoJson
                    .parseToJsonElement(
                        (
                            model.requests
                                .single()
                                .last()
                                .parts
                                .single() as LlmPart.Text
                        ).text,
                    ).jsonObject
            assertEquals("实验报告还没做", input.getValue("previous_answer").jsonPrimitive.content)
            assertEquals(listOf(completed), encoJson.decodeFromJsonElement<List<CampusCard>>(input.getValue("cards")))
        }

    @Test
    fun `聊天只渲染查询范围内的原始卡片`() =
        runBlocking {
            val model =
                FakeLlmClient(
                    """{"answer":"查到两张卡片","card_ids":["parcel","lecture"]}""",
                    """{"answer":"取件码是 007-03","card_ids":["parcel","parcel"]}""",
                    """{"answer":"没有日程","card_ids":[]}""",
                )
            val query = CampusCardQuery(model)
            assertEquals(
                CampusCardQueryResult("取件码是 007-03", listOf("parcel")),
                query.answerWithCards("我的快递", listOf(CampusCardScope.PARCEL), cards, now),
            )
            assertEquals(
                CampusCardQueryResult("没有日程", emptyList()),
                query.answerWithCards("我的日程", listOf(CampusCardScope.SCHEDULE), emptyList(), now),
            )
            assertEquals(3, model.requests.size)
        }

    @Test
    fun `跨栏目的问题只提供所问类别的卡片`() =
        runBlocking {
            val model = FakeLlmClient("""{"answer":"查到三条","card_ids":["task","lecture","parcel"]}""")
            val scopes = listOf(CampusCardScope.TASK, CampusCardScope.SCHEDULE, CampusCardScope.PARCEL)
            val result = CampusCardQuery(model).answerWithCards("待办、日程、快递分别有什么？", scopes, cards, now)
            val input =
                encoJson
                    .parseToJsonElement(
                        (
                            model.requests
                                .single()
                                .last()
                                .parts
                                .single() as LlmPart.Text
                        ).text,
                    ).jsonObject
            assertEquals(listOf("task", "lecture", "parcel"), result?.cardIds)
            assertEquals(listOf(cards[2], cards[1], cards[0]), encoJson.decodeFromJsonElement<List<CampusCard>>(input.getValue("cards")))
        }

    @Test
    fun `课表日程和综合查询提供与看板相同的卡片`() =
        runBlocking {
            val reply = """{"answer":"查询结果"}"""
            val model = FakeLlmClient(reply, reply, reply)
            val query = CampusCardQuery(model)
            val scopes = listOf(CampusCardScope.COURSE, CampusCardScope.SCHEDULE, CampusCardScope.BOARD)
            scopes.forEach { query.answer("有什么安排", it, cards, now) }
            val inputs =
                model.requests.map {
                    val input = encoJson.parseToJsonElement((it.last().parts.single() as LlmPart.Text).text).jsonObject
                    encoJson.decodeFromJsonElement<List<CampusCard>>(input.getValue("cards"))
                }
            assertEquals(listOf(listOf(cards[3]), listOf(cards[1]), cards), inputs)
        }

    @Test
    fun `查询只提供对应栏目数据且拒绝写入结果`() =
        runBlocking {
            val model = FakeLlmClient("""{"answer":"取件码是 007-03"}""", """{"op":"delete","id":"parcel"}""")
            val query = CampusCardQuery(model)
            assertEquals("取件码是 007-03", query.answer("取件码是什么", CampusCardScope.PARCEL, cards, now))
            val input =
                (
                    model.requests
                        .single()
                        .last()
                        .parts
                        .single() as LlmPart.Text
                ).text
            assertTrue(input.contains("007-03"))
            assertFalse(input.contains("校园讲座"))
            assertNull(query.answer("我的快递", CampusCardScope.PARCEL, cards, now))
        }

    @Test
    fun `快递指令不能写入另一个栏目`() =
        runBlocking {
            val invalid = """{"op":"create","fields":{"title":"讲座","date":"2026-11-23","content":{"type":"event"}}}"""
            val valid = """{"op":"create","fields":{"title":"快递","content":{"type":"parcel","pickupCode":"007-03"}}}"""
            val model = FakeLlmClient(invalid, valid)
            val editor = CampusCardEditor(model)
            val decision = editor.decide("记快递，取件码007-03", cards, now, scope = CampusCardScope.PARCEL)
            assertEquals(CampusCardContent.Parcel(pickupCode = "007-03"), (decision as CampusCardChange.Create).card.content)
            assertEquals(2, model.requests.size)
        }
}
