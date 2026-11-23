package xyz.her3.enco.core.campus

import kotlinx.serialization.Serializable
import java.time.DateTimeException
import java.time.LocalTime

@Serializable
data class CoursePeriod(
    val start: String = "",
    val end: String = "",
    val ref: CoursePeriodRef? = null,
)

@Serializable
data class CoursePeriodRef(
    val number: Int,
    val noon: Boolean = false,
) : Comparable<CoursePeriodRef> {
    override fun compareTo(other: CoursePeriodRef): Int = order.compareTo(other.order)

    internal val isValid: Boolean get() = number in 1..MAX_COURSE_PERIODS
    private val order: Int get() = if (noon) 4 * 100 + number else number * 100
}

@Serializable
data class CoursePeriodSpan(
    val first: CoursePeriodRef,
    val last: CoursePeriodRef = first,
) {
    internal val isValid: Boolean get() = first.isValid && last.isValid && first <= last
}

val defaultCoursePeriods: List<CoursePeriod> =
    listOf(
        CoursePeriod("08:25", "09:10"),
        CoursePeriod("09:15", "10:00"),
        CoursePeriod("10:10", "10:55"),
        CoursePeriod("11:00", "11:45"),
        CoursePeriod("13:50", "14:35"),
        CoursePeriod("14:40", "15:25"),
        CoursePeriod("15:35", "16:20"),
        CoursePeriod("16:25", "17:10"),
        CoursePeriod("18:40", "19:25"),
        CoursePeriod("19:30", "20:15"),
        CoursePeriod("20:20", "21:05"),
        CoursePeriod("21:10", "21:45"),
    ).mapIndexed { index, period -> period.copy(ref = CoursePeriodRef(index + 1)) }

const val MAX_COURSE_PERIODS = 24

fun validatedCoursePeriods(periods: List<CoursePeriod>): List<CoursePeriod>? {
    if (periods.size !in 1..MAX_COURSE_PERIODS * 2) return null
    val indexed =
        if (periods.all { it.ref == null }) {
            periods.sortedBy(CoursePeriod::start).mapIndexed { index, period -> period.copy(ref = CoursePeriodRef(index + 1)) }
        } else {
            periods.sortedBy(CoursePeriod::ref)
        }
    val refs = indexed.map(CoursePeriod::ref)
    if (refs.any { it == null || !it.isValid } || refs.distinct().size != refs.size) return null
    val timed = indexed.filter { it.start.isNotEmpty() || it.end.isNotEmpty() }
    if (timed.any { minutesOfDay(it.start) == null || minutesOfDay(it.end) == null || it.start >= it.end }) return null
    return indexed.takeIf { timed.zipWithNext().none { (first, second) -> first.end > second.start } }
}

fun storedCoursePeriods(periods: List<CoursePeriod>?): List<CoursePeriod> =
    if (periods == legacyDefaultCoursePeriods) defaultCoursePeriods else periods?.let(::validatedCoursePeriods) ?: defaultCoursePeriods

fun withSchoolTwelfthPeriod(periods: List<CoursePeriod>): List<CoursePeriod> {
    val twelfth = defaultCoursePeriods.last()
    val current = periods.firstOrNull { it.ref == twelfth.ref }
    if (current?.start?.isNotEmpty() == true) return periods
    if (current == null && !periods.containsAll(defaultCoursePeriods.dropLast(1))) return periods
    return validatedCoursePeriods(periods.filterNot { it.ref == twelfth.ref } + twelfth) ?: periods
}

fun migrateLegacyCourseCards(
    cards: List<CampusCard>,
    savedPeriods: List<CoursePeriod>?,
): List<CampusCard> {
    val periods = storedCoursePeriods(savedPeriods)
    if (!periods.containsAll(defaultCoursePeriods.dropLast(1))) return cards
    return cards.map { card ->
        val course = card.content as? CampusCardContent.Course
        if (course == null || course.periodSpan != null) return@map card
        val first = legacyDefaultCoursePeriods.indexOfFirst { it.start == course.start }
        val last = legacyDefaultCoursePeriods.indexOfFirst { it.end == course.end }
        if (first == -1 || last < first) return@map card
        // 旧版图片导入只存下换算后的钟点，只有两端都与旧预设吻合时才能找回节次。
        val span = CoursePeriodSpan(CoursePeriodRef(first + 1), CoursePeriodRef(last + 1))
        card.copy(content = course.copy(periodSpan = span), document = null).withCourseTimes(periods)
    }
}

fun coursePeriodsWithRows(
    periods: List<CoursePeriod>,
    periodCount: Int,
    noonCount: Int,
): List<CoursePeriod> {
    val indexed = (validatedCoursePeriods(periods) ?: defaultCoursePeriods).associateBy(CoursePeriod::ref)
    val detected =
        (1..periodCount.coerceIn(0, MAX_COURSE_PERIODS)).map { CoursePeriodRef(it) } +
            (1..noonCount.coerceIn(0, MAX_COURSE_PERIODS)).map { CoursePeriodRef(it, noon = true) }
    return (indexed.values + detected.filter { it !in indexed }.map { CoursePeriod(ref = it) }).sortedBy(CoursePeriod::ref)
}

fun CampusCard.withCourseTimes(periods: List<CoursePeriod>): CampusCard {
    val course = content as? CampusCardContent.Course ?: return this
    val span = course.periodSpan ?: return this
    val updated =
        course.copy(
            start = periods.firstOrNull { it.ref == span.first }?.start.orEmpty(),
            end = periods.firstOrNull { it.ref == span.last }?.end.orEmpty(),
        )
    return if (updated == course) this else copy(content = updated, document = null)
}

fun CampusCard.hasCourseRows(periods: List<CoursePeriod>): Boolean {
    val span = (content as? CampusCardContent.Course)?.periodSpan ?: return true
    return periods.any { it.ref == span.first } && periods.any { it.ref == span.last }
}

fun CampusCard.moveCourse(
    weekday: Int,
    target: CoursePeriodRef?,
    periods: List<CoursePeriod>,
): CampusCard? {
    val course = content as? CampusCardContent.Course ?: return null
    if (weekday !in 1..7) return null
    val date = course.date?.let { parseCampusDate(it) ?: return null }
    val movedDate = date?.plusDays((weekday - date.dayOfWeek.value).toLong())?.toString()
    val onDay = course.copy(weekday = weekday, date = movedDate)
    val moved = if (target == null) onDay else onDay.moveToPeriod(target, periods) ?: return null
    return if (moved == course) this else copy(content = moved, document = null).withCourseTimes(periods)
}

private fun CampusCardContent.Course.moveToPeriod(
    target: CoursePeriodRef,
    periods: List<CoursePeriod>,
): CampusCardContent.Course? {
    val targetIndex = periods.indexOfFirst { it.ref == target }
    if (targetIndex == -1) return null
    val span = periodSpan
    if (span != null) {
        val first = periods.indexOfFirst { it.ref == span.first }
        val last = periods.indexOfFirst { it.ref == span.last }
        if (first == -1 || last < first) return null
        val newLast = periods.getOrNull(targetIndex + last - first)?.ref ?: return null
        return copy(periodSpan = CoursePeriodSpan(target, newLast))
    }
    val duration = (minutesOfDay(end) ?: return null) - (minutesOfDay(start) ?: return null)
    val period = periods[targetIndex]
    val newStart = minutesOfDay(period.start) ?: return null
    val newEnd = newStart + duration
    if (duration <= 0 || newEnd >= 24 * 60) return null
    return copy(start = period.start, end = LocalTime.of(newEnd / 60, newEnd % 60).toString())
}

private val legacyDefaultCoursePeriods =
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

internal fun minutesOfDay(value: String): Int? =
    try {
        LocalTime.parse(value).takeIf { value.length == 5 && it.toString() == value }?.let { it.hour * 60 + it.minute }
    } catch (_: DateTimeException) {
        null
    }
