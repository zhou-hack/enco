package xyz.her3.enco.core.campus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import java.time.ZonedDateTime

class CampusCardQueryTest {
    private val now = ZonedDateTime.parse("2026-11-23T11:00:00+08:00[Asia/Taipei]")
    private val cards =
        listOf(
            CampusCard("parcel", "中通快递", content = CampusCardContent.Parcel(pickupCode = "007-03")),
            CampusCard("lecture", "校园讲座", date = "2026-11-23", content = CampusCardContent.CalendarEvent()),
        )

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
