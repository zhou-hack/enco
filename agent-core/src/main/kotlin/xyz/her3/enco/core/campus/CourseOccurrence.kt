package xyz.her3.enco.core.campus

import java.time.LocalDate
import java.time.LocalDateTime

data class CourseOccurrence(
    val title: String,
    val course: CampusCardContent.Course,
    val date: LocalDate,
    val inProgress: Boolean,
)

fun currentOrNextCourse(
    cards: List<CampusCard>,
    now: LocalDateTime,
): CourseOccurrence? {
    val today = now.toLocalDate()
    val minute = now.hour * 60 + now.minute
    return cards
        .asSequence()
        .mapNotNull { card ->
            val course = card.content as? CampusCardContent.Course ?: return@mapNotNull null
            if (course.weekday !in 1..7) return@mapNotNull null
            val start = minutesOfDay(course.start) ?: return@mapNotNull null
            val end = minutesOfDay(course.end)
            val offset = Math.floorMod(course.weekday - now.dayOfWeek.value, 7)
            val current = offset == 0 && end != null && minute in start until end
            val daysUntil = if (offset == 0 && !current && minute > start) 7 else offset
            CourseOccurrence(card.title, course, today.plusDays(daysUntil.toLong()), current)
        }.minWithOrNull(
            compareBy<CourseOccurrence> { !it.inProgress }
                .thenBy { it.date }
                .thenBy { it.course.start }
                .thenBy { it.title },
        )
}
