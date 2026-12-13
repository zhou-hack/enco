package xyz.her3.enco.core.campus

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

data class CampusReminder(
    val card: CampusCard,
    val start: ZonedDateTime,
    val alertAt: ZonedDateTime,
    val allDay: Boolean,
    val location: String,
) {
    val key: String get() = "${card.id}/${start.toLocalDateTime()}"
    val isCourse: Boolean get() = card.content is CampusCardContent.Course

    companion object {
        fun cardIdFromKey(key: String): String? = key.substringBeforeLast('/', "").takeIf { it.isNotBlank() && !key.endsWith('/') }
    }
}

fun upcomingCampusReminders(
    cards: List<CampusCard>,
    now: ZonedDateTime,
    delivered: Set<String> = emptySet(),
): List<CampusReminder> =
    cards
        .mapNotNull { card ->
            when (val content = card.content) {
                is CampusCardContent.Course -> {
                    val time = content.start.toReminderTime() ?: return@mapNotNull null
                    if (content.weekday !in 1..7) return@mapNotNull null
                    if (content.date != null) {
                        val date = parseCampusDate(content.date) ?: return@mapNotNull null
                        val start = date.atTime(time).atZone(now.zone)
                        if (!start.isAfter(now)) return@mapNotNull null
                        return@mapNotNull CampusReminder(card, start, start.minusMinutes(15), false, content.room)
                    }
                    val days = Math.floorMod(content.weekday - now.dayOfWeek.value, 7)
                    val date = now.toLocalDate().plusDays(days.toLong())
                    val thisWeek = date.atTime(time).atZone(now.zone)
                    val start = if (thisWeek.isAfter(now)) thisWeek else date.plusWeeks(1).atTime(time).atZone(now.zone)
                    val reminder = CampusReminder(card, start, start.minusMinutes(15), false, content.room)
                    if (reminder.key in delivered) {
                        val nextWeek =
                            start
                                .toLocalDate()
                                .plusWeeks(1)
                                .atTime(time)
                                .atZone(now.zone)
                        reminder.copy(start = nextWeek, alertAt = nextWeek.minusMinutes(15))
                    } else {
                        reminder
                    }
                }

                is CampusCardContent.CalendarEvent, CampusCardContent.Countdown -> {
                    val date =
                        try {
                            LocalDate.parse(card.date ?: return@mapNotNull null)
                        } catch (_: DateTimeException) {
                            return@mapNotNull null
                        }
                    val time = card.time?.toReminderTime()
                    if (card.time != null && time == null) return@mapNotNull null
                    val start = date.atTime(time ?: LocalTime.of(9, 0)).atZone(now.zone)
                    val until = if (time == null) date.plusDays(1).atStartOfDay(now.zone) else start
                    if (!until.isAfter(now)) return@mapNotNull null
                    val alertAt = if (time == null) start else start.minusMinutes(15)
                    CampusReminder(card, start, alertAt, time == null, (content as? CampusCardContent.CalendarEvent)?.location.orEmpty())
                }

                else -> {
                    null
                }
            }
        }.filterNot { it.key in delivered }

private fun String.toReminderTime(): LocalTime? = minutesOfDay(this)?.let { LocalTime.ofSecondOfDay(it * 60L) }
