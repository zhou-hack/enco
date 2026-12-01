package xyz.her3.enco.campus

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.her3.enco.core.campus.CampusCardContent
import xyz.her3.enco.core.campus.CoursePeriodRef
import xyz.her3.enco.core.campus.CoursePeriodSpan
import java.time.LocalDate

class FzScheduleImporterTest {
    @Test
    fun `parses date headers and course spans across occupied rows`() {
        val header =
            (1..7).joinToString("") { day ->
                val date = LocalDate.of(2026, 8, 31).plusDays((day - 1).toLong())
                "<td>星期${"一二三四五六日"[day - 1]}<br>$date</td>"
            }
        val emptyCells = (1..6).joinToString("") { "<td></td>" }
        val html =
            """
            <table>
              <tr>$header</tr>
              <tr><td>第1节</td><td rowspan="2"><div title="数学&#10;王老师&#10;A101"></div></td>$emptyCells</tr>
              <tr><td>第2节</td>$emptyCells</tr>
            </table>
            """.trimIndent()

        val cards = FzScheduleImporter().parseWeek(html)

        assertEquals(1, cards.size)
        val course = cards.single().content as CampusCardContent.Course
        assertEquals("数学", cards.single().title)
        assertEquals("王老师", cards.single().detail)
        assertEquals("A101", course.room)
        assertEquals("2026-08-31", course.date)
        assertEquals(CoursePeriodSpan(CoursePeriodRef(1), CoursePeriodRef(2)), course.periodSpan)
    }
}
