package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyCourseGridTest {
    private val periods = listOf(CoursePeriod("08:00", "08:45"), CoursePeriod("08:55", "09:40"))

    @Test
    fun sortsValidEditsAndRejectsOverlapsAndInvalidTimes() {
        assertEquals(periods, validatedCoursePeriods(periods.reversed()))
        assertNull(validatedCoursePeriods(listOf(periods.first(), CoursePeriod("08:44", "09:00"))))
        assertNull(validatedCoursePeriods(listOf(CoursePeriod("8:00", "08:45"))))
        assertNull(validatedCoursePeriods(listOf(CoursePeriod("11:00", "10:00"))))
    }

    @Test
    fun positionsEveryDayAndSpansMultiplePeriods() {
        val cards =
            listOf(
                course("monday", 1, "08:00", "09:40"),
                course("sunday", 7, "08:55", "09:40"),
            )
        val grid = weeklyCourseGrid(periods, cards)
        val monday = grid.blocks.first { it.weekday == 1 }
        val sunday = grid.blocks.first { it.weekday == 7 }

        assertEquals(0f, monday.offset, .001f)
        assertEquals(grid.height, monday.height, .001f)
        assertEquals(grid.rows.last().offset, sunday.offset, .001f)
        assertEquals(1f, sunday.height, .001f)
    }

    @Test
    fun preservesOffPeriodCoursesAndSeparatesOverlapsInTheirDay() {
        val cards =
            listOf(
                course("before", 3, "07:30", "07:50"),
                course("first", 3, "08:00", "08:45"),
                course("overlap", 3, "08:20", "09:20"),
                course("other-day", 4, "08:20", "09:20"),
                course("evening", 3, "19:00", "20:00"),
            )
        val grid = weeklyCourseGrid(periods, cards)
        val placement = grid.blocks.associateBy { it.card.id }

        assertEquals(cards.size, placement.size)
        assertTrue(placement.getValue("before").offset < grid.rows.first().offset)
        assertTrue(placement.getValue("evening").offset >= grid.rows.last().offset + 1f)
        assertEquals(2, placement.getValue("first").lanes)
        assertEquals(1, placement.getValue("overlap").lane)
        assertEquals(1, placement.getValue("other-day").lanes)
        assertEquals(1, placement.getValue("evening").lanes)
    }

    private fun course(
        id: String,
        weekday: Int,
        start: String,
        end: String,
    ) = CampusCard(id, id, content = CampusCardContent.Course(weekday, start, end))
}
