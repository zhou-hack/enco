package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.protocol.encoJson
import java.time.LocalDate
import java.time.ZonedDateTime

class CampusCardContentTest {
    @Test
    fun sixCardTypesRoundTripWithTheirOwnData() {
        val cases =
            listOf(
                """{"title":"准备事项","content":{"type":"checklist","items":[{"label":"打印讲义","done":true}]}}""" to
                    CampusCardContent.Checklist(listOf(CheckItem("打印讲义", true))),
                """{"title":"考试","date":"2026-12-05","content":{"type":"countdown"}}""" to CampusCardContent.Countdown,
                """{"title":"方案比较","content":{"type":"comparison","columns":["A","B"],"rows":[{"label":"价格","values":["10","20"]}]}}""" to
                    CampusCardContent.Comparison(listOf("A", "B"), listOf(ComparisonRow("价格", listOf("10", "20")))),
                """{"title":"预算差额","content":{"type":"bar_chart","unit":"元","points":[{"label":"周一","value":-5.5}]}}""" to
                    CampusCardContent.BarChart(listOf(BarPoint("周一", -5.5)), "元"),
                """{"title":"读书","content":{"type":"goal","current":18,"target":50,"unit":"本"}}""" to
                    CampusCardContent.Goal(18.0, 50.0, "本"),
                """{"title":"项目","content":{"type":"timeline","steps":[{"label":"开发","state":"active"}]}}""" to
                    CampusCardContent.Timeline(listOf(TimelineStep("开发", state = StepState.ACTIVE))),
            )
        for ((arguments, content) in cases) {
            val card = checkNotNull(CampusCardTool.parse(arguments))
            assertEquals(content, card.content)
            assertEquals(card, encoJson.decodeFromString<CampusCard>(encoJson.encodeToString(card)))
        }
    }

    @Test
    fun oldSavedCardsRemainReadable() {
        val card = encoJson.decodeFromString<CampusCard>("""{"id":"saved-1","title":"实验报告","date":"2026-11-19"}""")

        assertNull(card.content)
        assertEquals("saved-1", card.id)
        assertEquals(CampusCardGroup.TODAY, card.group(LocalDate.parse("2026-11-19")))
    }

    @Test
    fun rejectsIncompleteAndInvalidCardPayloads() {
        val invalid =
            listOf(
                """{"title":"考试","content":{"type":"countdown"}}""",
                """{"title":"对比","content":{"type":"comparison","columns":["A","B"],"rows":[{"label":"价格","values":["失配"]}]}}""",
                """{"title":"清单","content":{"type":"checklist","items":[{"label":"重名"},{"label":"重名"}]}}""",
                """{"title":"图","content":{"type":"bar_chart","points":[{"label":"周一","value":1e25}]}}""",
                """{"title":"目标","content":{"type":"goal","current":2,"target":0}}""",
                """{"title":"目标","content":{"type":"goal","current":2,"target":10,"steps":[]}}""",
                """{"title":"项目","content":{"type":"timeline","steps":[{"label":"开发","state":"unknown"}]}}""",
                """{"title":"卡片","content":{"type":"html","body":"<script>"}}""",
                """{"id":"existing","title":"不能指定 ID"}""",
            )
        invalid.forEach { assertNull(it, CampusCardTool.parse(it)) }
    }

    @Test
    fun togglingSavedChecklistKeepsIdentityAndRejectsStaleSnapshot() {
        val card =
            checkNotNull(
                CampusCardTool.parse("""{"title":"任务","content":{"type":"checklist","items":[{"label":"拿讲义"},{"label":"签到处集合"}]}}"""),
            )
        val change = checkNotNull(card.toggleItem(0))
        val written = checkNotNull(change.applyTo(listOf(card))).single()

        assertEquals(card.id, written.id)
        assertEquals(CampusCardContent.Checklist(listOf(CheckItem("拿讲义", true), CheckItem("签到处集合"))), written.content)
        assertNull(change.applyTo(listOf(written)))
        assertNull(written.toggleItem(2))
        assertNotNull(written.toggleItem(0))
    }

    @Test
    fun homeEditCanUpdateTypedDataWithoutChangingOtherFields() =
        runBlocking {
            val card = CampusCard("existing", "读书", "学期目标", content = CampusCardContent.Goal(18.0, 50.0, "本"))
            val model =
                object : LlmClient {
                    override fun stream(messages: List<LlmMessage>) =
                        flowOf(
                            """{"op":"update","id":"existing","fields":{"content":{"type":"goal","current":20,"target":50,"unit":"本"}}}""",
                        )
                }
            val change =
                CampusCardEditor(model)
                    .decide("读书进度改为20本", listOf(card), ZonedDateTime.parse("2026-11-19T08:00:00+08:00")) as CampusCardChange.Update

            assertEquals(card.copy(content = CampusCardContent.Goal(20.0, 50.0, "本")), change.after)
        }
}
