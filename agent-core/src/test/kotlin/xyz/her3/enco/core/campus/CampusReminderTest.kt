package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

class CampusReminderTest {
    private val friday = ZonedDateTime.parse("2026-11-20T23:50:00+08:00[Asia/Taipei]")

    @Test
    fun `timed event can remind on the previous date`() {
        val card = event("2026-11-21", "00:05")
        val reminder = upcomingCampusReminders(listOf(card), friday).single()
        assertEquals(friday, reminder.alertAt)
        assertEquals("图书馆", reminder.location)
        assertTrue(upcomingCampusReminders(listOf(card), friday, setOf(reminder.key)).isEmpty())
    }

    @Test
    fun `date only event reminds at nine and expires the following day`() {
        val card = event("2026-11-21", null)
        val reminder = upcomingCampusReminders(listOf(card), friday).single()
        assertEquals(friday.plusMinutes(550), reminder.alertAt)
        assertTrue(reminder.allDay)
        assertTrue(upcomingCampusReminders(listOf(card), friday.plusDays(2)).isEmpty())
    }

    @Test
    fun `notifies only for upcoming events and courses with valid times`() {
        val past = event("2026-11-20", "09:00")
        val badTime = event("2026-11-21", "29:10")
        val task = CampusCard("task", "交报告", date = "2026-11-21", time = "09:00")
        val noPeriodTime = CampusCard("course", "未知时间", content = CampusCardContent.Course(6))
        assertTrue(upcomingCampusReminders(listOf(past, badTime, task, noPeriodTime), friday).isEmpty())
    }

    @Test
    fun `delivered weekly course advances to next week before current class starts`() {
        val card = CampusCard("course", "机器视觉", content = CampusCardContent.Course(6, "00:05", "01:00", "C101"))
        val next = upcomingCampusReminders(listOf(card), friday).single()
        val following = upcomingCampusReminders(listOf(card), friday, setOf(next.key)).single()
        assertEquals(friday, next.alertAt)
        assertEquals(friday.plusWeeks(1), following.alertAt)
        assertEquals("C101", next.location)
        assertTrue(next.isCourse)
        assertFalse(next.key == following.key)
        assertEquals(following, upcomingCampusReminders(listOf(card), friday.plusMinutes(15)).single())
    }

    @Test
    fun `rescheduled event gets a new reminder and deletion drops it`() {
        val original = event("2026-11-21", "12:00")
        val previous = upcomingCampusReminders(listOf(original), friday).single()
        val moved = upcomingCampusReminders(listOf(original.copy(time = "14:00")), friday, setOf(previous.key)).single()
        assertEquals(previous.alertAt.plusHours(2), moved.alertAt)
        assertTrue(upcomingCampusReminders(emptyList(), friday).isEmpty())
    }

    @Test
    fun `reminder keys identify the same course across weeks even with slashes in the id`() {
        val course = CampusCardContent.Course(6, "00:05", "01:00", "C101")
        val card = CampusCard("import/42", "机器视觉", content = course)
        val first = upcomingCampusReminders(listOf(card), friday).single()
        val next = upcomingCampusReminders(listOf(card), friday, setOf(first.key)).single()
        assertEquals(card.id, CampusReminder.cardIdFromKey(first.key))
        assertEquals(card.id, CampusReminder.cardIdFromKey(next.key))
    }

    @Test
    fun `incomplete reminder keys have no target`() {
        assertNull(CampusReminder.cardIdFromKey("course"))
        assertNull(CampusReminder.cardIdFromKey("/2026-11-21T00:05"))
        assertNull(CampusReminder.cardIdFromKey("course/"))
    }

    private fun event(
        date: String,
        time: String?,
    ): CampusCard = CampusCard("event", "活动", date = date, time = time, content = CampusCardContent.CalendarEvent("图书馆"))
}
