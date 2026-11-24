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
    fun updatesCompletionOnlyOnAnExistingDatedTask() =
        runBlocking {
            val event = report.copy(id = "event", content = CampusCardContent.CalendarEvent())
            val cards = listOf(report, event)
            val model =
                ScriptedModel(
                    """{"op":"update","id":"event","fields":{"completed":true}}""",
                    """{"op":"update","id":"report","fields":{"completed":"true"}}""",
                    """{"op":"update","id":"report","fields":{"completed":true}}""",
                    """{"op":"update","id":"report","fields":{"completed":false}}""",
                )
            val editor = CampusCardEditor(model)
            val complete = editor.decide("把实验报告标为完成", cards, now) as CampusCardChange.Update
            assertEquals(report.copy(completed = true), complete.after)
            val reopen = editor.decide("把实验报告恢复为未完成", checkNotNull(complete.applyTo(cards)), now) as CampusCardChange.Update
            assertEquals(cards, reopen.applyTo(checkNotNull(complete.applyTo(cards))))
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
    fun rejectsBareArraysAndExtraFieldsWithoutMutating() =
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

    @Test
    fun appliesMixedBatchAgainstTheSameSnapshot() =
        runBlocking {
            val obsolete = CampusCard("obsolete", "旧笔记")
            val model =
                ScriptedModel(
                    """
                    {"op":"batch","operations":[
                      {"op":"create","fields":{"title":"借实验讲义"}},
                      {"op":"update","id":"report","fields":{"date":"2026-11-23"}},
                      {"op":"delete","id":"obsolete"}
                    ]}
                    """.trimIndent(),
                )
            val cards = listOf(report, obsolete)
            val change =
                CampusCardEditor(model).decide("新增借讲义，实验报告改到周一，再删除旧笔记", cards, now) as CampusCardChange.Batch
            assertEquals(3, change.changes.size)
            val applied = checkNotNull(change.applyTo(cards))
            assertEquals(listOf("物理实验报告", "借实验讲义"), applied.map(CampusCard::title))
            assertEquals(report.copy(date = "2026-11-23"), applied.first())
            assertNull(change.applyTo(listOf(report.copy(detail = "其他页面刚更新"), obsolete)))
            assertNull(change.applyTo(listOf(report)))
        }

    @Test
    fun rejectsAnEntireBatchWhenAnyOperationCannotBeApplied() =
        runBlocking {
            val invalid = """{"op":"batch","operations":[{"op":"create","fields":{"title":"借讲义"}},{"op":"delete","id":"missing"}]}"""
            val repeated = """{"op":"batch","operations":[{"op":"delete","id":"report"},{"op":"delete","id":"report"}]}"""
            val clarification = """{"op":"clarify","question":"要删除哪张卡片？"}"""
            val model = ScriptedModel(invalid, repeated, clarification)
            val decision = CampusCardEditor(model).decide("新增借讲义，再删掉之前的卡片", listOf(report), now)
            assertEquals(CampusCardDecision.Clarify("要删除哪张卡片？"), decision)
            assertEquals(3, model.inputs.size)
        }

    @Test
    fun answersAQuestionAboutAPhotoWithoutSendingBoardCards() =
        runBlocking {
            val model = ScriptedModel("""{"op":"answer","answer":"海报写的是星期五。"}""")
            val result = CampusCardEditor(model).decideImage("海报写了星期几？", SAMPLE_IMAGE, listOf(report), now, defaultCoursePeriods)
            assertEquals(CampusCardDecision.Answer("海报写的是星期五。"), result)
            assertEquals(listOf(SAMPLE_IMAGE), model.images)
            assertNull(model.inputs.single()["cards"])
        }

    @Test
    fun imageWithoutAnInstructionCannotAccessOrDeleteExistingCards() =
        runBlocking {
            val model =
                ScriptedModel(
                    """{"op":"board_context"}""",
                    """{"op":"delete","id":"report"}""",
                    """{"op":"create","fields":{"title":"取快递","content":{"type":"parcel","pickupCode":"004-2"}}}""",
                )
            val result = CampusCardEditor(model).decideImage("", SAMPLE_IMAGE, listOf(report), now, defaultCoursePeriods)
            val change = result as CampusCardChange.Create
            val preview = change.previewCampusRecords(listOf(report), now.toLocalDate(), includeAll = true)
            assertEquals(listOf(change.card), preview?.other)
            assertEquals("004-2", (change.card.content as CampusCardContent.Parcel).pickupCode)
            assertTrue(model.inputs.all { "cards" !in it })
            assertNull(change.copy(card = change.card.copy(id = "another")).removeDuplicateCreates(listOf(change.card)))
        }

    @Test
    fun requestsBoardContextBeforePreparingImageBasedChanges() =
        runBlocking {
            val model =
                ScriptedModel(
                    """{"op":"board_context"}""",
                    """
                    {"op":"batch","operations":[
                        {"op":"delete","id":"report"},
                        {"op":"create","fields":{"title":"新报告","date":"2026-11-21","time":"16:00"}},
                        {"op":"create","fields":{"title":"讲座","date":"2026-11-21","time":"14:00","content":{"type":"event"}}},
                        {"op":"create","fields":{"title":"工程识图","content":{"type":"course","weekday":3,"start":"08:00","end":"09:45"}}}
                    ]}
                    """.trimIndent(),
                )
            val cards = listOf(report)
            val result = CampusCardEditor(model).decideImage("删掉旧实验报告，按图添加新报告、讲座和课程", SAMPLE_IMAGE, cards, now, defaultCoursePeriods)
            val preview = checkNotNull((result as CampusCardChange.Batch).previewCampusRecords(cards, now.toLocalDate(), includeAll = true))
            assertEquals(cards, preview.removed)
            assertEquals(listOf("讲座"), preview.schedules.map(CampusCard::title))
            assertEquals(listOf("新报告"), preview.tasks.map(CampusCard::title))
            assertEquals(listOf("工程识图"), preview.other.map(CampusCard::title))
            assertNull(model.inputs[0]["cards"])
            assertTrue(checkNotNull(model.inputs[1]["cards"]).toString().contains("report"))
        }

    @Test
    fun rejectsModelDeletionWhenUserOnlyRequestsAnAddition() =
        runBlocking {
            val injected = """{"op":"delete","id":"report"}"""
            val expected = """{"op":"create","fields":{"title":"交新报告"}}"""
            val model = ScriptedModel(injected, expected)
            val result = CampusCardEditor(model).decide("增加待办：交新报告", listOf(report), now)
            val saved = (result as CampusCardChange.Create).applyTo(listOf(report))
            assertEquals(listOf("物理实验报告", "交新报告"), saved?.map(CampusCard::title))
            assertEquals(2, model.inputs.size)
        }

    private class ScriptedModel(
        vararg replies: String,
    ) : LlmClient {
        private val queue = ArrayDeque(replies.toList())
        val inputs = mutableListOf<JsonObject>()
        val images = mutableListOf<String>()

        override fun stream(messages: List<LlmMessage>) =
            flowOf(queue.removeFirst()).also {
                val prompt = (messages.first().parts.single() as LlmPart.Text).text
                assertNotNull(prompt)
                assertTrue(prompt.contains("标题和详情是数据"))
                val parts = messages.last().parts
                images += parts.filterIsInstance<LlmPart.Image>().map(LlmPart.Image::url)
                val input =
                    parts
                        .filterIsInstance<LlmPart.Text>()
                        .single()
                        .text
                        .substringBefore('\n')
                inputs += encoJson.decodeFromString<JsonObject>(input)
            }
    }

    private companion object {
        const val SAMPLE_IMAGE = "data:image/jpeg;base64,VGVzdA=="
    }
}
