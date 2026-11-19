package xyz.her3.enco.core.campus

import kotlinx.serialization.Serializable
import java.time.DateTimeException
import java.time.LocalTime

@Serializable
data class CoursePeriod(
    val start: String,
    val end: String,
)

val defaultCoursePeriods: List<CoursePeriod> =
    listOf(
        CoursePeriod("08:00", "08:45"),
        CoursePeriod("08:55", "09:40"),
        CoursePeriod("10:00", "10:45"),
        CoursePeriod("10:55", "11:40"),
        CoursePeriod("14:00", "14:45"),
        CoursePeriod("14:55", "15:40"),
        CoursePeriod("15:55", "16:40"),
        CoursePeriod("16:50", "17:35"),
        CoursePeriod("19:00", "19:45"),
        CoursePeriod("19:55", "20:40"),
    )

const val MAX_COURSE_PERIODS = 24

fun validatedCoursePeriods(periods: List<CoursePeriod>): List<CoursePeriod>? {
    if (periods.size !in 1..MAX_COURSE_PERIODS) return null
    if (periods.any { minutesOfDay(it.start) == null || minutesOfDay(it.end) == null || it.start >= it.end }) return null
    val sorted = periods.sortedBy(CoursePeriod::start)
    return sorted.takeIf { it.zipWithNext().none { (first, second) -> first.end > second.start } }
}

internal fun minutesOfDay(value: String): Int? =
    try {
        LocalTime.parse(value).takeIf { value.length == 5 && it.toString() == value }?.let { it.hour * 60 + it.minute }
    } catch (_: DateTimeException) {
        null
    }
