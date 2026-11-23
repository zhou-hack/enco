package xyz.her3.enco.core.campus

import java.time.LocalDate

data class CampusChangePreview(
    val change: CampusCardChange,
    val schedules: List<CampusCard>,
    val tasks: List<CampusCard>,
    val other: List<CampusCard>,
    val removed: List<CampusCard>,
)

fun CampusCardChange.previewCampusRecords(
    cards: List<CampusCard>,
    today: LocalDate,
): CampusChangePreview? {
    val updated = applyTo(cards) ?: return null
    val beforeById = cards.associateBy(CampusCard::id)
    val afterIds = updated.map(CampusCard::id).toSet()
    val changed = updated.filter { it != beforeById[it.id] }.toSet()
    val overview = campusOverview(updated, today)
    val schedules = overview.importantDates.filter { it in changed }
    val tasks =
        overview.tasks.values
            .flatten()
            .filter { it in changed }
    if (schedules.isEmpty() && tasks.isEmpty()) return null
    return CampusChangePreview(
        this,
        schedules,
        tasks,
        (changed - schedules.toSet() - tasks.toSet()).toList(),
        cards.filter { it.id !in afterIds },
    )
}
