package xyz.her3.enco.core.campus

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
): WeeklyCourseGrid {
    val slots =
        (validatedCoursePeriods(periods) ?: defaultCoursePeriods).map {
            it to Slot(checkNotNull(minutesOfDay(it.start)), checkNotNull(minutesOfDay(it.end)))
        }
    val lessons =
        cards.mapNotNull { card ->
            val course = card.content as? CampusCardContent.Course ?: return@mapNotNull null
            val start = minutesOfDay(course.start) ?: return@mapNotNull null
            val end = minutesOfDay(course.end) ?: return@mapNotNull null
            if (course.weekday !in 1..7 || start >= end) return@mapNotNull null
            Lesson(card, course.weekday, Slot(start, end))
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
        val hasLesson = lessons.any { it.slot.start < end && it.slot.end > start }
        segment(Slot(start, end), if (hasLesson) ((end - start) / 45f).coerceAtLeast(.18f) else .14f)
    }

    var position = minOf(slots.first().second.start, lessons.minOfOrNull { it.slot.start } ?: Int.MAX_VALUE)
    val rows =
        slots.map { (period, slot) ->
            gap(position, slot.start)
            val row = CourseGridRow(period, offset)
            segment(slot, 1f)
            position = slot.end
            row
        }
    gap(position, lessons.maxOfOrNull { it.slot.end } ?: position)

    fun coordinate(minute: Int): Float {
        val area = axes.first { minute <= it.slot.end }
        return area.offset + area.height * (minute - area.slot.start) / (area.slot.end - area.slot.start)
    }

    val blocks = mutableListOf<CourseGridBlock>()
    for ((weekday, day) in lessons.groupBy(Lesson::weekday)) {
        val cluster = mutableListOf<Pair<Lesson, Int>>()
        val laneEnds = mutableListOf<Int>()

        fun flush() {
            for ((lesson, lane) in cluster) {
                val top = coordinate(lesson.slot.start)
                val bottom = coordinate(lesson.slot.end)
                blocks += CourseGridBlock(lesson.card, weekday, top, bottom - top, lane, laneEnds.size)
            }
            cluster.clear()
            laneEnds.clear()
        }
        for (lesson in day.sortedWith(compareBy<Lesson> { it.slot.start }.thenBy { it.slot.end })) {
            if (laneEnds.all { it <= lesson.slot.start }) flush()
            val lane = laneEnds.indexOfFirst { it <= lesson.slot.start }
            if (lane < 0) {
                cluster += lesson to laneEnds.size
                laneEnds += lesson.slot.end
            } else {
                cluster += lesson to lane
                laneEnds[lane] = lesson.slot.end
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
    val slot: Slot,
)
