package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import java.time.ZonedDateTime

class ScreenshotScheduleExtractorTest {
    private val now = ZonedDateTime.parse("2026-11-19T11:00:00+08:00[Asia/Taipei]")

    @Test
    fun usesTheImageAndLocalDateToBuildAValidatedUnstoredDraft() =
        runBlocking {
            val image = "data:image/jpeg;base64,dGVzdA=="
            val result =
                ScreenshotScheduleExtractor(
                    object : LlmClient {
                        override fun stream(messages: List<LlmMessage>) =
                            flowOf(
                                """{"event":{"title":"校园讲座","date":"2026-11-21","time":"14:30","endTime":"16:00","location":"图书馆报告厅"}}""",
                            ).also {
                                val (localDate, photo) = messages.last().parts
                                assertTrue((localDate as LlmPart.Text).text.contains("2026-11-19"))
                                assertEquals(image, (photo as LlmPart.Image).url)
                            }
                    },
                ).recognize(image, now) as ScreenshotScheduleResult.Draft
            assertEquals("校园讲座", result.card.title)
            assertEquals("2026-11-21", result.card.date)
            assertEquals("14:30", result.card.time)
            assertEquals(CampusCardContent.CalendarEvent("图书馆报告厅", "16:00"), result.card.content)
            assertEquals(listOf(result.card), campusOverview(listOf(result.card), now.toLocalDate()).importantDates)
        }

    @Test
    fun acceptsDateOnlyAndUnderstandsNoEvent() =
        runBlocking {
            val draft = recognize("""{"event":{"title":"报名日","date":"2026-11-21"}}""") as ScreenshotScheduleResult.Draft
            assertNull(draft.card.time)
            assertEquals(ScreenshotScheduleResult.NoEvent, recognize("""{"event":null}"""))
        }

    @Test
    fun rejectsUnknownCommandsAndMalformedDatesOrTimes() =
        runBlocking {
            for (reply in listOf(
                """{"event":{"title":"讲座","date":"2026-11-21"},"op":"delete"}""",
                """{"event":{"title":"讲座","date":"2026-02-31"}}""",
                """{"event":{"title":"讲座","date":"2026-11-21","time":"14:30","endTime":"13:00"}}""",
                """{"event":{"title":"讲座","date":"2026-11-21","endTime":"13:00"}}""",
                "X".repeat(12_001),
            )) {
                assertNull(recognize(reply))
            }
        }

    private suspend fun recognize(reply: String): ScreenshotScheduleResult? =
        ScreenshotScheduleExtractor(
            object : LlmClient {
                override fun stream(messages: List<LlmMessage>) = flowOf(reply.take(6), reply.drop(6))
            },
        ).recognize("image", now)
}
