package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

class CampusCardDetailWriterTest {
    @Test
    fun retriesMalformedDetailsAndKeepsTheResultAsNativeSections() =
        runBlocking {
            val model =
                ScriptedModel(
                    """{"summary":"缺少段落","sections":[]}""",
                    """{"summary":"实验前打印讲义。","sections":[{"title":"准备","text":"打印实验讲义。"}]}""",
                )
            val card =
                CampusCard(
                    id = "local-only-id",
                    title = "实验准备",
                    content = CampusCardContent.Checklist(listOf(CheckItem("打印讲义", done = true))),
                )
            val document = CampusCardDetailWriter(model).write(card)

            assertEquals(CampusCardDocument("实验前打印讲义。", listOf(CampusCardSection("准备", "打印实验讲义。"))), document)
            assertEquals(2, model.inputs.size)
            assertFalse(model.inputs.first().contains("local-only-id"))
            assertFalse(model.inputs.first().contains("\"done\":true"))
            assertFalse(model.inputs.first().contains("\"detail\""))
            assertTrue(model.inputs.first().contains("打印讲义"))
            val saved = card.copy(document = document)
            assertEquals(saved, encoJson.decodeFromString<CampusCard>(encoJson.encodeToString(saved)))
            assertEquals(saved.detailSource(), saved.toggleItem(0)?.after?.detailSource())
        }

    @Test
    fun whenEditingTheUnderlyingCardTheOldDocumentIsDiscarded() =
        runBlocking {
            val card = CampusCard("saved", "实验", document = CampusCardDocument("课堂实验", listOf(CampusCardSection("内容", "记录结果"))))
            val model = ScriptedModel("""{"op":"update","id":"saved","fields":{"title":"实验复习"}}""")
            val date = ZonedDateTime.parse("2026-11-19T08:00:00+08:00")
            val change = CampusCardEditor(model).decide("修改标题", listOf(card), date) as CampusCardChange.Update

            assertNull(change.after.document)
            assertFalse(model.inputs.single().contains("\"document\""))
        }

    @Test
    fun weeklyCourseRequiresARealDayAndAnIncreasingTimeRange() {
        val valid = """{"title":"高等数学","content":{"type":"course","weekday":1,"start":"08:00","end":"09:45","room":"A302"}}"""
        assertEquals(CampusCardContent.Course(1, "08:00", "09:45", "A302"), CampusCardTool.parse(valid)?.content)
        assertNull(CampusCardTool.parse(valid.replace("\"weekday\":1", "\"weekday\":8")))
        assertNull(CampusCardTool.parse(valid.replace("09:45", "07:45")))
        assertNull(CampusCardTool.parse(valid.replace("08:00", "24:00")))
    }

    @Test
    fun coursePromptUsesLocalizedWeekdayInsteadOfInternalCodes() =
        runBlocking {
            val card = CampusCard("test", "高等数学", content = CampusCardContent.Course(1, "08:00", "09:45", "A302"))
            val model = ScriptedModel("""{"summary":"周一上课","sections":[{"title":"教室","text":"A302"}]}""")

            CampusCardDetailWriter(model).write(card)

            assertTrue(model.inputs.single().contains("星期一"))
            assertFalse(model.inputs.single().contains("weekday"))
            assertTrue(model.inputs.single().contains("A302"))
        }

    private class ScriptedModel(
        vararg replies: String,
    ) : LlmClient {
        private val remaining = ArrayDeque(replies.toList())
        val inputs = mutableListOf<String>()

        override fun stream(messages: List<LlmMessage>) =
            flowOf(remaining.removeFirst()).also {
                inputs += (messages.last().parts.single() as LlmPart.Text).text
            }
    }
}
