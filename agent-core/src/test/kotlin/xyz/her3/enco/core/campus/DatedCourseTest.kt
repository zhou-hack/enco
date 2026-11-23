package xyz.her3.enco.core.campus

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.protocol.encoJson
import java.time.LocalDate
import java.time.ZonedDateTime

class DatedCourseTest {
    private val now = ZonedDateTime.parse("2026-11-23T10:45:00+08:00[Asia/Taipei]")
    private val tomorrow = now.toLocalDate().plusDays(1)
    private val periodSpan = CoursePeriodSpan(CoursePeriodRef(5), CoursePeriodRef(6))

    @Test
    fun `按相对日期和节次录入时校验星期与已配置的节次`() =
        runBlocking {
            val model =
                FakeLlmClient(
                    courseReply(weekday = 3, lastPeriod = 6),
                    courseReply(weekday = 2, lastPeriod = 24),
                    courseReply(weekday = 2, lastPeriod = 6),
                )
            val change =
                CampusCardEditor(model).decide(
                    "明天下午第五、第六节要上工程识图，教室 B304。",
                    emptyList(),
                    now,
                    scope = CampusCardScope.COURSE,
                ) as CampusCardChange.Create
            val input =
                (
                    model.requests
                        .first()
                        .last()
                        .parts
                        .single() as LlmPart.Text
                ).text
            assertTrue(input.contains("course_periods"))
            assertEquals(3, model.requests.size)
            val card = change.card.withCourseTimes(defaultCoursePeriods)
            val stored = encoJson.decodeFromString<CampusCard>(encoJson.encodeToString(card))
            assertEquals(
                CampusCardContent.Course(2, "13:50", "15:25", "B304", periodSpan, tomorrow.toString()),
                stored.content,
            )
        }

    @Test
    fun `单次课程只进入对应周并在当天提醒一次`() {
        val card = datedCourse()
        val weekly = card.copy(id = "weekly", content = (card.content as CampusCardContent.Course).copy(date = null))
        assertEquals(
            setOf(card.id, weekly.id),
            weeklyCourseGrid(defaultCoursePeriods, listOf(card, weekly), tomorrow)
                .blocks
                .map {
                    it.card.id
                }.toSet(),
        )
        assertEquals(
            listOf(weekly),
            weeklyCourseGrid(defaultCoursePeriods, listOf(card, weekly), tomorrow.plusWeeks(1)).blocks.map { it.card },
        )
        assertEquals(tomorrow, currentOrNextCourse(listOf(card), now.toLocalDateTime())?.date)
        val reminder = upcomingCampusReminders(listOf(card), now).single()
        assertEquals(tomorrow.atTime(13, 35).atZone(now.zone), reminder.alertAt)
        assertTrue(upcomingCampusReminders(listOf(card), now, setOf(reminder.key)).isEmpty())
        assertTrue(upcomingCampusReminders(listOf(card), now.plusDays(2)).isEmpty())
        assertNull(currentOrNextCourse(listOf(card), now.plusDays(2).toLocalDateTime()))
    }

    @Test
    fun `单次课程在同周拖动后仅在新日期参与冲突核对`() {
        val moved = checkNotNull(datedCourse().moveCourse(3, CoursePeriodRef(5), defaultCoursePeriods))
        val movedDate = tomorrow.plusDays(1)
        assertEquals(movedDate.toString(), (moved.content as CampusCardContent.Course).date)

        fun event(date: LocalDate): CampusCard =
            CampusCard("event", "活动", date = date.toString(), time = "14:00", content = CampusCardContent.CalendarEvent())
        assertTrue(campusScheduleConflicts(event(tomorrow), listOf(moved)).isEmpty())
        assertEquals(moved.title, campusScheduleConflicts(event(movedDate), listOf(moved)).single().title)
        assertTrue(campusScheduleConflicts(event(movedDate.plusWeeks(1)), listOf(moved)).isEmpty())
    }

    private fun datedCourse(): CampusCard =
        CampusCard(
            "dated",
            "工程识图",
            content = CampusCardContent.Course(2, "13:50", "15:25", "B304", periodSpan, tomorrow.toString()),
        )

    private fun courseReply(
        weekday: Int,
        lastPeriod: Int,
    ): String =
        """
        {"op":"create","fields":{"title":"工程识图","content":{"type":"course","date":"$tomorrow","weekday":$weekday,
          "room":"B304","periodSpan":{"first":{"number":5},"last":{"number":$lastPeriod}}}}}
        """.trimIndent()
}
