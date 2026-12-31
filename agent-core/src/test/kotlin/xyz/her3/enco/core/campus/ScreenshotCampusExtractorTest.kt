package xyz.her3.enco.core.campus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import java.time.ZonedDateTime

class ScreenshotCampusExtractorTest {
    private val now = ZonedDateTime.parse("2026-11-23T11:00:00+08:00[Asia/Taipei]")

    @Test
    fun `一次识别将课程日程和快递分到对应栏目`() =
        runBlocking {
            val image = "data:image/jpeg;base64,dGVzdA=="
            val model =
                FakeLlmClient(
                    """
                    {"timetable":{"courses":[{"title":"高等数学","weekday":1,"firstPeriod":1,"lastPeriod":2}]},
                     "events":[{"title":"校园讲座","date":"2026-11-24","time":"14:30","endTime":"16:00","location":"报告厅"}],
                     "parcels":[{"title":"中通快递","pickupPoint":"东门驿站","pickupCode":"007-03"}]}
                    """.trimIndent(),
                )
            val draft = checkNotNull(ScreenshotCampusExtractor(model).recognize(image, now, defaultCoursePeriods))
            val (context, photo) =
                model.requests
                    .single()
                    .last()
                    .parts
            assertTrue((context as LlmPart.Text).text.contains("2026-11-23"))
            assertEquals(image, (photo as LlmPart.Image).url)

            val course = checkNotNull(draft.timetable).courses.single()
            assertEquals("高等数学", course.title)
            assertEquals(
                CoursePeriodSpan(CoursePeriodRef(1), CoursePeriodRef(2)),
                (course.content as CampusCardContent.Course).periodSpan,
            )
            val overview = campusOverview(draft.cards + course, now.toLocalDate())
            val event = overview.importantDates.single()
            assertEquals("2026-11-24", event.date)
            assertEquals("14:30", event.time)
            assertEquals(CampusCardContent.CalendarEvent("报告厅", "16:00"), event.content)
            assertEquals(CampusCardContent.Parcel(pickupPoint = "东门驿站", pickupCode = "007-03"), overview.inbox.single().content)
        }

    @Test
    fun `长截图分段图片按顺序进入同一识别请求`() =
        runBlocking {
            val images = listOf("top-image", "middle-image", "bottom-image")
            val model = FakeLlmClient("""{"timetable":null,"events":[],"parcels":[],"tasks":[]}""")

            checkNotNull(ScreenshotCampusExtractor(model).recognize(images, now, defaultCoursePeriods))

            val parts =
                model.requests
                    .single()
                    .last()
                    .parts
            assertEquals(4, parts.size)
            assertTrue((parts.first() as LlmPart.Text).text.contains("2026-11-23"))
            assertEquals(images, parts.drop(1).map { (it as LlmPart.Image).url })
        }

    @Test
    fun `保留日期明确的日程并丢弃无效项目`() =
        runBlocking {
            val draft =
                checkNotNull(
                    recognize(
                        """
                        {"timetable":null,"events":[{"title":"报名日","date":"2026-11-24"},
                         {"title":"讲座","date":"2026-02-31"},
                         {"title":"讲座","date":"2026-11-24","time":"14:30","endTime":"13:00"},
                         {"title":"讲座","date":"2026-11-24","endTime":"13:00"}],
                         "parcels":[{"title":"快递","pickupCode":7},{"title":"包裹","op":"delete"}]}
                        """.trimIndent(),
                    ),
                )
            assertEquals(5, draft.unreadable)
            assertEquals("报名日", draft.cards.single().title)
            assertNull(draft.cards.single().time)
        }

    @Test
    fun `区分空截图和无效模型回复`() =
        runBlocking {
            assertTrue(checkNotNull(recognize("""{"timetable":null,"events":[],"parcels":[]}""")).isEmpty)
            assertNull(recognize("""{"timetable":null,"events":[],"parcels":[],"op":"delete"}"""))
            assertNull(recognize("X".repeat(65_537)))
        }

    private suspend fun recognize(reply: String): ScreenshotCampusDraft? =
        ScreenshotCampusExtractor(FakeLlmClient(reply)).recognize("image", now, defaultCoursePeriods)
}
