package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.protocol.encoJson
import java.time.LocalDate

class CampusOverviewTest {
    private val today = LocalDate.parse("2026-11-19")

    @Test
    fun assignsEachNonCourseCardToOnePanelAndSortsUpcomingDates() {
        val exam = CampusCard("exam", "期末考", date = "2027-01-12", content = CampusCardContent.Countdown)
        val oldExam = CampusCard("oldExam", "期末考", date = exam.date)
        val registration = CampusCard("registration", "报名截止", date = "2026-11-20", content = CampusCardContent.Countdown)
        val past = CampusCard("past", "已结束活动", date = "2026-11-18", content = CampusCardContent.Countdown)
        val todo = CampusCard("report", "交实验报告", date = today.toString())
        val checklist = CampusCard("list", "实验准备", content = CampusCardContent.Checklist(listOf(CheckItem("带电脑"))))
        val note = CampusCard("note", "日历")
        val data = CampusCard("data", "本周阅读", date = today.toString(), content = CampusCardContent.Goal(2.0, 4.0))
        val course = CampusCard("course", "机械制图", content = CampusCardContent.Course(3, "18:40", "21:45"))

        val overview = campusOverview(listOf(exam, oldExam, todo, past, checklist, registration, note, data, course), today)

        assertEquals(mapOf(CampusCardGroup.INBOX to listOf(checklist), CampusCardGroup.TODAY to listOf(todo)), overview.tasks)
        assertEquals(listOf(registration, exam, oldExam, past), overview.importantDates)
        assertEquals(listOf(data, note), overview.inbox)
    }

    @Test
    fun plainDatedTasksCanBeCompletedAndReopenedAcrossStorageRoundTrip() {
        val task = encoJson.decodeFromString<CampusCard>("""{"id":"report","title":"交实验报告","date":"2026-11-19"}""")
        assertFalse(task.completed)
        val completed = checkNotNull(task.toggleTask()).after
        val reloaded = encoJson.decodeFromString<CampusCard>(encoJson.encodeToString(completed))
        assertTrue(reloaded.completed)
        assertEquals(task, reloaded.toggleTask()?.after)
        assertNull(task.copy(date = null).toggleTask())
        assertNull(task.copy(content = CampusCardContent.Countdown).toggleTask())
    }
}
