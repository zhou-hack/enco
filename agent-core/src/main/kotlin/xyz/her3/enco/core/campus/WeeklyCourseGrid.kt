package xyz.her3.enco.core.campus

import java.time.DayOfWeek
import java.time.LocalDate

data class CourseGridRow(
    val period: CoursePeriod,
    val offset: Float,
)

data class CourseGridBlock(
    val card: CampusCard,
    val weekday: Int,
    val offset: Float,
    val height: Float,
    val lane: Int,
    val lanes: Int,
)

data class WeeklyCourseGrid(
    val rows: List<CourseGridRow>,
    val blocks: List<CourseGridBlock>,
    val height: Float,
)

fun weeklyCourseGrid(
    periods: List<CoursePeriod>,
    cards: List<CampusCard>,
    weekOf: LocalDate = LocalDate.now(),
): WeeklyCourseGrid {
    val schedule = validatedCoursePeriods(periods) ?: defaultCoursePeriods
    val startOfWeek = weekOf.with(DayOfWeek.MONDAY)
    val endOfWeek = startOfWeek.plusDays(6)
    val courses =
        cards.mapNotNull { card ->
            val course = card.content as? CampusCardContent.Course ?: return@mapNotNull null
            val date = course.date?.let { parseCampusDate(it) ?: return@mapNotNull null }
            if (date != null && date !in startOfWeek..endOfWeek) return@mapNotNull null
            card to course
        }
    val fixed =
        courses.mapNotNull { (card, course) ->
            if (course.periodSpan != null) return@mapNotNull null
            val start = minutesOfDay(course.start) ?: return@mapNotNull null
            val end = minutesOfDay(course.end) ?: return@mapNotNull null
            if (course.weekday !in 1..7 || start >= end) return@mapNotNull null
            card to Slot(start, end)
        }
    val axes = mutableListOf<Segment>()
    var offset = 0f

    fun segment(
        slot: Slot,
        height: Float,
    ) {
        axes += Segment(slot, offset, height)
        offset += height
    }

    fun gap(
        start: Int,
        end: Int,
    ) {
        if (start >= end) return
        val hasLesson = fixed.any { (_, slot) -> slot.start < end && slot.end > start }
        segment(Slot(start, end), if (hasLesson) ((end - start) / 45f).coerceAtLeast(.18f) else .14f)
    }

    var position =
        minOf(
            schedule.firstNotNullOfOrNull { minutesOfDay(it.start) } ?: Int.MAX_VALUE,
            fixed.minOfOrNull { (_, slot) -> slot.start } ?: Int.MAX_VALUE,
        )
    val rows =
        schedule.map { period ->
            val start = minutesOfDay(period.start)
            val end = minutesOfDay(period.end)
            if (start == null || end == null) {
                CourseGridRow(period, offset).also { offset += 1f }
            } else {
                gap(position, start)
                val row = CourseGridRow(period, offset)
                segment(Slot(start, end), 1f)
                position = end
                row
            }
        }
    gap(position, fixed.maxOfOrNull { (_, slot) -> slot.end } ?: position)

    fun coordinate(
        minute: Int,
        end: Boolean = false,
    ): Float {
        val area = axes.first { minute < it.slot.end || (end && minute == it.slot.end) }
        return area.offset + area.height * (minute - area.slot.start) / (area.slot.end - area.slot.start)
    }

    val offsets = rows.associate { it.period.ref to it.offset }
    val lessons =
        fixed.map { (card, slot) ->
            val weekday = (card.content as CampusCardContent.Course).weekday
            Lesson(card, weekday, coordinate(slot.start), coordinate(slot.end, end = true))
        } +
            courses.mapNotNull { (card, course) ->
                val span = course.periodSpan ?: return@mapNotNull null
                val start = offsets[span.first] ?: return@mapNotNull null
                val end = offsets[span.last] ?: return@mapNotNull null
                if (course.weekday !in 1..7 || start > end) return@mapNotNull null
                Lesson(card, course.weekday, start, end + 1f)
            }

    val blocks = mutableListOf<CourseGridBlock>()
    for ((weekday, day) in lessons.groupBy(Lesson::weekday)) {
        val cluster = mutableListOf<Pair<Lesson, Int>>()
        val laneEnds = mutableListOf<Float>()

        fun flush() {
            for ((lesson, lane) in cluster) {
                blocks += CourseGridBlock(lesson.card, weekday, lesson.start, lesson.end - lesson.start, lane, laneEnds.size)
            }
            cluster.clear()
            laneEnds.clear()
        }
        for (lesson in day.sortedWith(compareBy<Lesson> { it.start }.thenBy { it.end })) {
            if (laneEnds.all { it <= lesson.start }) flush()
            val lane = laneEnds.indexOfFirst { it <= lesson.start }
            if (lane < 0) {
                cluster += lesson to laneEnds.size
                laneEnds += lesson.end
            } else {
                cluster += lesson to lane
                laneEnds[lane] = lesson.end
            }
        }
        flush()
    }
    return WeeklyCourseGrid(rows, blocks, offset)
}

private data class Slot(
    val start: Int,
    val end: Int,
)

private data class Segment(
    val slot: Slot,
    val offset: Float,
    val height: Float,
)

private data class Lesson(
    val card: CampusCard,
    val weekday: Int,
    val start: Float,
    val end: Float,
)
