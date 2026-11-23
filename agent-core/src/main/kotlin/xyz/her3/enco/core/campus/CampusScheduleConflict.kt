package xyz.her3.enco.core.campus

import java.time.DateTimeException
import java.time.LocalDate

data class CampusScheduleConflict(
    val title: String,
    val start: String,
    val end: String?,
    val isCourse: Boolean,
)

fun campusScheduleConflicts(
    event: CampusCard,
    cards: List<CampusCard>,
): List<CampusScheduleConflict> {
    val content = event.content as? CampusCardContent.CalendarEvent ?: return emptyList()
    val date =
        try {
            LocalDate.parse(event.date ?: return emptyList())
        } catch (_: DateTimeException) {
            return emptyList()
        }
    val target = scheduleTime(event.time, content.endTime) ?: return emptyList()
    return cards
        .asSequence()
        .filter { it.id != event.id }
        .mapNotNull { card ->
            val other = card.content
            val time =
                when (other) {
                    is CampusCardContent.CalendarEvent -> {
                        if (card.date == event.date) scheduleTime(card.time, other.endTime) else null
                    }

                    is CampusCardContent.Course -> {
                        val onDate = if (other.date == null) other.weekday == date.dayOfWeek.value else other.date == event.date
                        if (onDate) scheduleTime(other.start, other.end) else null
                    }

                    else -> {
                        null
                    }
                } ?: return@mapNotNull null
            if (target.startMinute >= time.endMinute || time.startMinute >= target.endMinute) return@mapNotNull null
            CampusScheduleConflict(card.title, time.start, time.end, other is CampusCardContent.Course)
        }.sortedWith(compareBy(CampusScheduleConflict::start, CampusScheduleConflict::title))
        .toList()
}

private data class ScheduleTime(
    val start: String,
    val end: String?,
    val startMinute: Int,
    val endMinute: Int,
)

private fun scheduleTime(
    start: String?,
    end: String?,
): ScheduleTime? {
    val startMinute = start?.let(::minutesOfDay) ?: return null
    val endMinute = end?.let(::minutesOfDay)?.takeIf { it > startMinute }
    // 缺少结束时间时只占已知的开始分钟，避免把余下时段误判为冲突。
    return ScheduleTime(start, end.takeIf { endMinute != null }, startMinute, endMinute ?: startMinute + 1)
}
