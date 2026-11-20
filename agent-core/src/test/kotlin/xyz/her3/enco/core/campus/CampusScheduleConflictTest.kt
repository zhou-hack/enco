package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusScheduleConflictTest {
    @Test
    fun `reports same day events and weekly courses in time order`() {
        val screenshot = event("screenshot", "14:30", "16:00")
        val agenda = event("agenda", "15:00", "15:30")
        val course = CampusCard("course", "机器视觉", content = CampusCardContent.Course(1, "13:50", "14:35"))
        val otherDay = agenda.copy(id = "other-day", date = "2026-11-24")
        val otherWeekday = course.copy(id = "other-weekday", content = CampusCardContent.Course(2, "14:45", "15:30"))
        val cards = listOf(agenda, otherDay, otherWeekday, screenshot, course)

        assertEquals(
            listOf(
                CampusScheduleConflict("机器视觉", "13:50", "14:35", true),
                CampusScheduleConflict("agenda", "15:00", "15:30", false),
            ),
            campusScheduleConflicts(screenshot, cards),
        )
    }

    @Test
    fun `adjacent schedules are not conflicts`() {
        val screenshot = event("screenshot", "14:30", "16:00")
        val before = event("before", "13:00", "14:30")
        val after = event("after", "16:00", "17:00")
        assertTrue(campusScheduleConflicts(screenshot, listOf(before, after)).isEmpty())
    }

    @Test
    fun `start only counts at its known time`() {
        val screenshot = event("screenshot", "15:00", null)
        val sameStart = event("same", "15:00", null)
        val running = event("running", "14:30", "15:30")
        val ended = event("ended", "14:30", "15:00")
        val later = event("later", "15:01", "16:00")
        assertEquals(
            listOf("running", "same"),
            campusScheduleConflicts(screenshot, listOf(sameStart, running, ended, later)).map { it.title },
        )
        assertEquals(listOf("screenshot"), campusScheduleConflicts(running, listOf(screenshot)).map { it.title })
    }

    @Test
    fun `missing start times and non scheduled cards are skipped`() {
        val dateOnly = event("date-only", null, null)
        val timed = event("screenshot", "14:30", "16:00")
        val countdown = timed.copy(id = "countdown", content = CampusCardContent.Countdown)
        val unknownCourse = CampusCard("course", "未知时间", content = CampusCardContent.Course(1))
        assertTrue(campusScheduleConflicts(timed, listOf(dateOnly, countdown, unknownCourse)).isEmpty())
        assertTrue(campusScheduleConflicts(dateOnly, listOf(timed)).isEmpty())
    }

    private fun event(
        id: String,
        start: String?,
        end: String?,
    ): CampusCard = CampusCard(id, id, date = "2026-11-23", time = start, content = CampusCardContent.CalendarEvent(endTime = end))
}
