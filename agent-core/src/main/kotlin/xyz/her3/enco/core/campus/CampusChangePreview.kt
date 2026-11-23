package xyz.her3.enco.core.campus

import java.time.LocalDate

data class CampusChangePreview(
    val change: CampusCardChange,
    val schedules: List<CampusCard>,
    val tasks: List<CampusCard>,
    val other: List<CampusCard>,
    val removed: List<CampusCard>,
)

fun CampusCardChange.removeDuplicateCreates(cards: List<CampusCard>): CampusCardChange? {
    val changes = if (this is CampusCardChange.Batch) changes else listOf(this)
    val creates = changes.filterIsInstance<CampusCardChange.Create>()
    if (creates.size != changes.size) return this
    val courses = creates.map(CampusCardChange.Create::card).filter { it.content is CampusCardContent.Course }
    val newCourses = newCourseCards(cards, courses).toSet()
    val seen = cards.map { it.detailSource().copy(id = "") }.toMutableSet()
    val unique =
        creates.filter { (card) ->
            if (card.content is CampusCardContent.Course) card in newCourses else seen.add(card.detailSource().copy(id = ""))
        }
    return when (unique.size) {
        0 -> null
        1 -> unique.single()
        else -> CampusCardChange.Batch(unique)
    }
}

fun CampusCardChange.previewCampusRecords(
    cards: List<CampusCard>,
    today: LocalDate,
    includeAll: Boolean = false,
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
    if (!includeAll && schedules.isEmpty() && tasks.isEmpty()) return null
    return CampusChangePreview(
        this,
        schedules,
        tasks,
        (changed - schedules.toSet() - tasks.toSet()).toList(),
        cards.filter { it.id !in afterIds },
    )
}
