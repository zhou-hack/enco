package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CourseOccurrenceTest {
    private val drawing = course("机械制图", 3, "18:40", "21:45")
    private val electronics = course("电工电子技术基础", 5, "13:50", "15:25")
    private val monday = course("高等应用数学", 1, "15:35", "17:10")

    @Test
    fun switchesFromUpcomingToActiveAtStartAndToNextCourseAtEnd() {
        val cards = listOf(electronics, drawing)
        val before = checkNotNull(currentOrNextCourse(cards, LocalDateTime.parse("2026-11-18T18:39:59")))
        assertEquals(drawing.title, before.title)
        assertFalse(before.inProgress)
        for (time in listOf("18:40", "21:44:59")) {
            val current = checkNotNull(currentOrNextCourse(cards, LocalDateTime.parse("2026-11-18T$time")))
            assertEquals(drawing.title, current.title)
            assertTrue(current.inProgress)
        }
        val next = checkNotNull(currentOrNextCourse(cards, LocalDateTime.parse("2026-11-18T21:45")))
        assertEquals(electronics.title, next.title)
        assertEquals(LocalDate.parse("2026-11-20"), next.date)
    }

    @Test
    fun findsNextWeekAfterLastCourseAndRepeatsASingleWeeklyCourse() {
        val afterFriday = LocalDateTime.parse("2026-11-20T21:45")
        val next = checkNotNull(currentOrNextCourse(listOf(electronics, monday, drawing), afterFriday))
        assertEquals(monday.title, next.title)
        assertEquals(LocalDate.parse("2026-11-23"), next.date)

        val followingFriday = checkNotNull(currentOrNextCourse(listOf(electronics), afterFriday))
        assertEquals(LocalDate.parse("2026-11-27"), followingFriday.date)
    }

    @Test
    fun keepsAConfirmableStartButRequiresAnEndToMarkCourseActive() {
        val unknown = course("待设置", 4, "", "")
        val note = CampusCard("note", "期末考", date = "2026-11-19")
        val date = LocalDateTime.parse("2026-11-19T13:00")
        assertNull(currentOrNextCourse(listOf(unknown, note), date))
        val incomplete = course("午间课程", 4, "13:30", "")
        assertEquals(incomplete.title, currentOrNextCourse(listOf(unknown, incomplete, electronics), date)?.title)
        assertEquals(electronics.title, currentOrNextCourse(listOf(incomplete, electronics), date.plusHours(1))?.title)
    }

    private fun course(
        name: String,
        day: Int,
        start: String,
        end: String,
    ) = CampusCard(name, name, content = CampusCardContent.Course(day, start, end))
}
