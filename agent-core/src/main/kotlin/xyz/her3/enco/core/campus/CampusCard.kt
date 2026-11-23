package xyz.her3.enco.core.campus

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

@Serializable
data class CampusCard(
    val id: String,
    val title: String,
    val detail: String = "",
    val date: String? = null,
    val time: String? = null,
    val content: CampusCardContent? = null,
    val document: CampusCardDocument? = null,
    val completed: Boolean = false,
) {
    fun group(today: LocalDate): CampusCardGroup {
        val day = date?.let(LocalDate::parse) ?: return CampusCardGroup.INBOX
        return when {
            day <= today -> CampusCardGroup.TODAY
            day <= today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)) -> CampusCardGroup.WEEK
            else -> CampusCardGroup.LATER
        }
    }

    fun toggleItem(index: Int): CampusCardChange.Update? {
        val checklist = content as? CampusCardContent.Checklist ?: return null
        val item = checklist.items.getOrNull(index) ?: return null
        val items = checklist.items.toMutableList()
        items[index] = item.copy(done = !item.done)
        return CampusCardChange.Update(this, copy(content = checklist.copy(items = items)))
    }

    fun toggleTask(): CampusCardChange.Update? =
        if (content == null && date != null) CampusCardChange.Update(this, copy(completed = !completed)) else null

    fun detailSource(): CampusCard {
        val checklist = content as? CampusCardContent.Checklist
        return copy(
            document = null,
            completed = false,
            content = checklist?.copy(items = checklist.items.map { it.copy(done = false) }) ?: content,
        )
    }
}

enum class CampusCardGroup {
    TODAY,
    WEEK,
    INBOX,
    LATER,
}

sealed interface CampusCardDecision {
    data class Clarify(
        val question: String,
    ) : CampusCardDecision

    data class Answer(
        val text: String,
    ) : CampusCardDecision
}

sealed interface CampusCardChange : CampusCardDecision {
    data class Create(
        val card: CampusCard,
    ) : CampusCardChange

    data class Update(
        val before: CampusCard,
        val after: CampusCard,
    ) : CampusCardChange

    data class Delete(
        val card: CampusCard,
    ) : CampusCardChange

    data class Batch(
        val changes: List<CampusCardChange>,
    ) : CampusCardChange {
        init {
            require(changes.isNotEmpty() && changes.none { it is Batch })
        }
    }

    fun applyTo(cards: List<CampusCard>): List<CampusCard>? =
        when (this) {
            is Create -> if (cards.none { it.id == card.id }) cards + card else null
            is Update -> if (before in cards) cards.map { if (it == before) after else it } else null
            is Delete -> if (card in cards) cards - card else null
            is Batch -> changes.fold<CampusCardChange, List<CampusCard>?>(cards) { current, change -> current?.let(change::applyTo) }
        }
}
