package xyz.her3.enco.core.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeeklyCourseGridTest {
    private val periods = listOf(CoursePeriod("08:00", "08:45"), CoursePeriod("08:55", "09:40"))

    @Test
    fun sortsValidEditsAndRejectsOverlapsAndInvalidTimes() {
        assertEquals(periods, validatedCoursePeriods(periods.reversed())?.map { it.copy(ref = null) })
        assertNull(validatedCoursePeriods(listOf(periods.first(), CoursePeriod("08:44", "09:00"))))
        assertNull(validatedCoursePeriods(listOf(CoursePeriod("8:00", "08:45"))))
        assertNull(validatedCoursePeriods(listOf(CoursePeriod("11:00", "10:00"))))
    }

    @Test
    fun usesTheCampusTwelvePeriodScheduleAndKeepsCustomTimes() {
        assertEquals(12, defaultCoursePeriods.size)
        assertEquals(CoursePeriod("08:25", "09:10", CoursePeriodRef(1)), storedCoursePeriods(null).first())
        assertEquals(CoursePeriod("21:10", "21:45", CoursePeriodRef(12)), defaultCoursePeriods.last())
        val custom = listOf(CoursePeriod("07:50", "08:40"))
        assertEquals("07:50", storedCoursePeriods(custom).first().start)
    }

    @Test
    fun fillsThePreviouslyUntimedTwelfthPeriodWithoutReplacingCustomTimes() {
        val old = defaultCoursePeriods.dropLast(1)
        val twelfth = CoursePeriodRef(12)
        val withNoon = coursePeriodsWithRows(old, 12, 2)
        val lesson =
            CampusCard("drawing", "机械制图", content = CampusCardContent.Course(3, periodSpan = CoursePeriodSpan(CoursePeriodRef(9), twelfth)))
        val filled = withSchoolTwelfthPeriod(withNoon)
        assertEquals("21:45", (lesson.withCourseTimes(filled).content as CampusCardContent.Course).end)
        assertEquals(2, filled.count { it.ref?.noon == true })
        assertEquals(defaultCoursePeriods, withSchoolTwelfthPeriod(old))
        val custom = old + CoursePeriod("21:15", "22:00", twelfth)
        assertEquals(custom, withSchoolTwelfthPeriod(custom))
        val conflict = withNoon + CoursePeriod("21:35", "22:00", CoursePeriodRef(13))
        assertEquals(conflict, withSchoolTwelfthPeriod(conflict))
    }

    @Test
    fun movesPeriodCoursesByWeekdayAndKeepsTheirNumberOfRows() {
        val periods = coursePeriodsWithRows(defaultCoursePeriods, 12, 2)
        val span = CoursePeriodSpan(CoursePeriodRef(9), CoursePeriodRef(12))
        val lesson = CampusCard("drawing", "机械制图", content = CampusCardContent.Course(3, periodSpan = span)).withCourseTimes(periods)
        val moved = checkNotNull(lesson.moveCourse(5, CoursePeriodRef(5), periods))
        assertEquals(lesson.id, moved.id)
        assertEquals(
            CampusCardContent.Course(5, "13:50", "17:10", periodSpan = CoursePeriodSpan(CoursePeriodRef(5), CoursePeriodRef(8))),
            moved.content,
        )
        assertNull(lesson.moveCourse(4, CoursePeriodRef(11), periods))
        assertEquals((lesson.content as CampusCardContent.Course).copy(weekday = 4), lesson.moveCourse(4, null, periods)?.content)
    }

    @Test
    fun movesFixedClockCoursesWithoutChangingTheirDuration() {
        val lesson = course("manual", 3, "10:25", "11:20")
        assertEquals(
            CampusCardContent.Course(6, "13:50", "14:45"),
            lesson.moveCourse(6, CoursePeriodRef(5), defaultCoursePeriods)?.content,
        )
        assertEquals(CampusCardContent.Course(6, "10:25", "11:20"), lesson.moveCourse(6, null, defaultCoursePeriods)?.content)
    }

    @Test
    fun restoresLegacyCoursesToTheirNumberedRowsOnTheSchoolPreset() {
        val periods = coursePeriodsWithRows(defaultCoursePeriods, 12, 2)
        val english = course("english", 3, "08:00", "09:40")
        val sports = course("sports", 2, "10:00", "11:40")
        val afternoon = course("afternoon", 5, "15:55", "17:35")
        val fixed = course("fixed", 2, "12:30", "13:30")
        val cards = listOf(english, sports, afternoon, fixed)
        val migrated = migrateLegacyCourseCards(cards, periods)
        assertEquals(cards.map(CampusCard::id), migrated.map(CampusCard::id))
        assertEquals(fixed, migrated.last())
        assertEquals(migrated, migrateLegacyCourseCards(migrated, periods))
        assertEquals(cards, migrateLegacyCourseCards(cards, listOf(CoursePeriod("07:50", "08:40"))))
        val grid = weeklyCourseGrid(periods, migrated)
        val rows = grid.rows.associateBy { it.period.ref }
        for ((id, first, last) in listOf(Triple("english", 1, 2), Triple("sports", 3, 4), Triple("afternoon", 7, 8))) {
            val from = rows.getValue(CoursePeriodRef(first))
            val to = rows.getValue(CoursePeriodRef(last))
            val block = grid.blocks.single { it.card.id == id }
            val course = block.card.content as CampusCardContent.Course
            assertEquals(from.offset, block.offset, .001f)
            assertEquals(to.offset + 1f, block.offset + block.height, .001f)
            assertEquals(from.period.start, course.start)
            assertEquals(to.period.end, course.end)
        }
    }

    @Test
    fun insertsNoonRowsWithoutChangingRegularNumbersAndKeepsUnknownPeriodBlocks() {
        val periods = coursePeriodsWithRows(defaultCoursePeriods, 13, 2)
        val span = CoursePeriodSpan(CoursePeriodRef(9), CoursePeriodRef(13))
        val lesson = CampusCard("bounded", "机械制图", content = CampusCardContent.Course(3, periodSpan = span)).withCourseTimes(periods)
        val grid = weeklyCourseGrid(periods, listOf(lesson))
        assertEquals(
            listOf(CoursePeriodRef(4), CoursePeriodRef(1, true), CoursePeriodRef(2, true), CoursePeriodRef(5)),
            grid.rows
                .drop(3)
                .take(4)
                .map { it.period.ref },
        )
        assertEquals("", periods.last().start)
        val course = lesson.content as CampusCardContent.Course
        assertEquals("18:40", course.start)
        assertEquals("", course.end)
        val first = grid.rows.single { it.period.ref == span.first }.offset
        val end = grid.rows.single { it.period.ref == span.last }.offset + 1
        assertEquals(first, grid.blocks.single().offset, .001f)
        assertEquals(end, grid.blocks.single().offset + grid.blocks.single().height, .001f)
        val edited = periods.dropLast(1) + CoursePeriod("21:50", "22:35", CoursePeriodRef(13))
        assertEquals("22:35", (lesson.withCourseTimes(edited).content as CampusCardContent.Course).end)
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
