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
            val date =
                if (course.date == null) {
                    today.plusDays(Math.floorMod(course.weekday - now.dayOfWeek.value, 7).toLong())
                } else {
                    parseCampusDate(course.date)?.takeUnless { it < today } ?: return@mapNotNull null
                }
            val current = date == today && end != null && minute in start until end
            val next =
                if (date == today && !current && minute > start) {
                    if (course.date != null) return@mapNotNull null
                    date.plusWeeks(1)
                } else {
                    date
                }
            CourseOccurrence(card.title, course, next, current)
        }.minWithOrNull(
            compareBy<CourseOccurrence> { !it.inProgress }
                .thenBy { it.date }
                .thenBy { it.course.start }
                .thenBy { it.title },
        )
}
