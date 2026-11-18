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
) {
    fun group(today: LocalDate): CampusCardGroup {
        val day = date?.let(LocalDate::parse) ?: return CampusCardGroup.INBOX
        return when {
            day <= today -> CampusCardGroup.TODAY
            day <= today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)) -> CampusCardGroup.WEEK
            else -> CampusCardGroup.LATER
        }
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

    fun applyTo(cards: List<CampusCard>): List<CampusCard>? =
        when (this) {
            is Create -> if (cards.none { it.id == card.id }) cards + card else null
            is Update -> if (before in cards) cards.map { if (it == before) after else it } else null
            is Delete -> if (card in cards) cards - card else null
        }
}
