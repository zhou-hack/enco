package xyz.her3.enco.core.campus

import java.time.LocalDate

data class CampusOverview(
    val tasks: Map<CampusCardGroup, List<CampusCard>>,
    val importantDates: List<CampusCard>,
    val inbox: List<CampusCard>,
)

enum class CampusCardScope {
    BOARD,
    COURSE,
    SCHEDULE,
    PARCEL,
    TASK,
    ;

    fun select(
        cards: List<CampusCard>,
        today: LocalDate,
    ): List<CampusCard> =
        when (this) {
            BOARD -> cards
            COURSE -> cards.filter { it.content is CampusCardContent.Course }
            SCHEDULE -> campusOverview(cards, today).importantDates
            PARCEL -> cards.filter { it.content is CampusCardContent.Parcel }
            TASK -> campusOverview(cards, today).tasks.values.flatten()
        }
}

fun campusOverview(
    cards: List<CampusCard>,
    today: LocalDate,
): CampusOverview {
    val visible = cards.filterNot { it.content is CampusCardContent.Course }
    val countdowns =
        visible
            .filter { it.content == CampusCardContent.Countdown && it.date != null }
            .map { it.title to it.date }
            .toSet()
    val (dates, remaining) =
        visible.partition {
            it.content == CampusCardContent.Countdown || it.content is CampusCardContent.CalendarEvent ||
                (it.content == null && (it.title to it.date) in countdowns)
        }
    val (tasks, inbox) = remaining.partition { it.content is CampusCardContent.Checklist || (it.content == null && it.date != null) }
    val byTime = compareBy<CampusCard> { it.date }.thenBy { it.time }
    val (upcoming, past) = dates.sortedWith(byTime).partition { it.date.orEmpty() >= today.toString() }
    return CampusOverview(
        tasks.sortedWith(compareBy<CampusCard> { it.completed }.then(byTime)).groupBy { it.group(today) },
        upcoming + past.asReversed(),
        inbox.asReversed(),
    )
}
