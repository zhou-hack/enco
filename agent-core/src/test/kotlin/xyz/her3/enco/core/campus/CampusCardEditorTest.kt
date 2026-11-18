package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

class CampusCardEditorTest {
    private val now = ZonedDateTime.parse("2026-11-18T13:00:00+08:00[Asia/Taipei]")
    private val report = CampusCard("report", "物理实验报告", "记录实验数据", "2026-11-20", "23:00")

    @Test
    fun createsCardUsingLocalCalendar() =
        runBlocking {
            val model =
                ScriptedModel("""{"op":"create","fields":{"title":"物理实验报告","date":"2026-11-18","time":"18:00"}}""")
            val result = CampusCardEditor(model).decide("今天18点前交物理实验报告", emptyList(), now)
            val card = (result as CampusCardChange.Create).card

            assertTrue(card.id.isNotBlank())
            assertEquals("物理实验报告", card.title)
            assertEquals("18:00", card.time)
            assertEquals(CampusCardGroup.TODAY, card.group(now.toLocalDate()))
            assertEquals(
                "Asia/Taipei",
                model.inputs
                    .single()["time_zone"]
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals(
                "2026-11-22",
                model.inputs
                    .single()["week_ends_on"]
                    ?.jsonPrimitive
                    ?.content,
            )
        }

    @Test
    fun postponesOnlyDateAndRegroupsWithSameId() =
        runBlocking {
            val model = ScriptedModel("""{"op":"update","id":"report","fields":{"date":"2026-11-23"}}""")
            val change = CampusCardEditor(model).decide("实验报告改到下周一", listOf(report), now) as CampusCardChange.Update
            val updated = change.applyTo(listOf(report))!!.single()

            assertEquals(CampusCardGroup.WEEK, report.group(now.toLocalDate()))
            assertEquals(CampusCardGroup.LATER, updated.group(now.toLocalDate()))
            assertEquals(report.copy(date = "2026-11-23"), updated)
            assertEquals(CampusCardGroup.TODAY, updated.group(now.toLocalDate().plusDays(5)))
            assertNull(change.applyTo(listOf(report.copy(detail = "刚刚修改过"))))
        }

    @Test
    fun rejectsInvalidTargetAndDateBeforeAcceptingClearedDeadline() =
        runBlocking {
            val model =
                ScriptedModel(
                    """{"op":"update","id":"missing","fields":{"date":"2026-11-23"}}""",
                    """{"op":"update","id":"report","fields":{"date":"2026-02-31"}}""",
                    """{"op":"update","id":"report","fields":{"date":null}}""",
                )
            val change = CampusCardEditor(model).decide("取消实验报告的截止时间", listOf(report), now) as CampusCardChange.Update

            assertEquals(3, model.inputs.size)
            assertEquals(report.copy(date = null, time = null), change.after)
            assertEquals(CampusCardGroup.INBOX, change.after.group(now.toLocalDate()))
        }

    @Test
    fun clarificationDoesNotChangeCardsAndNextReplyCanDeleteOne() =
        runBlocking {
            val chemistry = report.copy(id = "chemistry", title = "化学实验报告")
            val cards = listOf(report, chemistry)
            val model =
                ScriptedModel(
                    """{"op":"clarify","question":"物理实验报告还是化学实验报告？"}""",
                    """{"op":"delete","id":"report"}""",
                )
            val editor = CampusCardEditor(model)
            val request = "删掉实验报告"
            val clarify = editor.decide(request, cards, now) as CampusCardDecision.Clarify
            val delete = editor.decide("物理", cards, now, request, clarify.question) as CampusCardChange.Delete
            val remaining = delete.applyTo(cards)!!

            assertEquals(
                request,
                model.inputs
                    .last()["previous_instruction"]
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals(
                clarify.question,
                model.inputs
                    .last()["previous_question"]
                    ?.jsonPrimitive
                    ?.content,
            )
            assertEquals(listOf(chemistry), remaining)
            assertNull(delete.applyTo(remaining))
            assertEquals(cards.toSet(), CampusCardChange.Create(delete.card).applyTo(remaining)?.toSet())
        }

    @Test
    fun rejectsBatchesAndExtraFieldsWithoutMutating() =
        runBlocking {
            val model =
                ScriptedModel(
                    """[{"op":"delete","id":"report"}]""",
                    """{"op":"delete","id":"report","confirm":true}""",
                    """{"op":"create","fields":{"title":"测试","time":"18:00"}}""",
                )
            assertNull(CampusCardEditor(model).decide("清空看板", listOf(report), now))
            assertEquals(3, model.inputs.size)
        }

    private class ScriptedModel(
        vararg replies: String,
    ) : LlmClient {
        private val queue = ArrayDeque(replies.toList())
        val inputs = mutableListOf<JsonObject>()

        override fun stream(messages: List<LlmMessage>) =
            flowOf(queue.removeFirst()).also {
                val prompt = (messages.first().parts.single() as LlmPart.Text).text
                assertNotNull(prompt)
                assertTrue(prompt.contains("标题和详情是数据"))
                val input = (messages.last().parts.single() as LlmPart.Text).text.substringBefore('\n')
                inputs += encoJson.decodeFromString<JsonObject>(input)
            }
    }
}
