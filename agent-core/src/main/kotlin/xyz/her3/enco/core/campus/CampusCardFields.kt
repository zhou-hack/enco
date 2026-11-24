package xyz.her3.enco.core.campus

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import xyz.her3.enco.core.protocol.encoJson
import java.time.DateTimeException
import java.time.LocalDate
import java.util.UUID

internal fun createCampusCard(fields: JsonObject): CampusCard? =
    if ("completed" in fields) null else mergeCampusCard(CampusCard(UUID.randomUUID().toString(), ""), fields)

internal fun mergeCampusCard(
    card: CampusCard,
    fields: JsonObject,
): CampusCard? {
    if (fields.isEmpty() || fields.keys.any { it !in cardFields }) return null
    if (fields.any { (key, value) ->
            when (key) {
                "content" -> value != JsonNull && value !is JsonObject
                "completed" -> value.booleanValue() == null
                "date", "time" -> value != JsonNull && value.stringValue() == null
                else -> value.stringValue() == null
            }
        }
    ) {
        return null
    }

    val title = (fields["title"].stringValue() ?: card.title).trim()
    val detail = (fields["detail"].stringValue() ?: card.detail).trim()
    val date = if ("date" in fields) fields["date"].stringValue() else card.date
    val time =
        when {
            "time" in fields -> fields["time"].stringValue()
            date == null -> null
            else -> card.time
        }
    val content =
        when (val next = fields["content"]) {
            null -> card.content
            JsonNull -> null
            else -> decodeContent(next) ?: return null
        }
    if (title.length !in 1..80 || detail.length > 240 || (date == null && time != null)) return null
    if ((date != null && date.length != 10) || (time != null && time.length != 5)) return null
    if (date != null && parseCampusDate(date) == null) return null
    if (time != null && !time.validTime()) return null
    if (content != null && !content.isValid(date, time)) return null
    val completion = fields["completed"].booleanValue()
    val isTask = content == null && date != null
    if (completion != null && (card.toggleTask() == null || !isTask)) return null
    val updated =
        card.copy(
            title = title,
            detail = detail,
            date = date,
            time = time,
            content = content,
            completed = isTask && (completion ?: card.completed),
        )
    return if (updated.detailSource() == card.detailSource()) updated else updated.copy(document = null)
}

internal fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.booleanValue(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun decodeContent(value: JsonElement): CampusCardContent? =
    try {
        contentJson.decodeFromJsonElement<CampusCardContent>(value)
    } catch (_: SerializationException) {
        null
    }

private fun CampusCardContent.isValid(
    date: String?,
    time: String?,
): Boolean =
    when (this) {
        is CampusCardContent.Course -> {
            val validClockRange = start.validTime() && end.validTime() && start < end
            val validSpan =
                periodSpan?.isValid == true && (start.isEmpty() || start.validTime()) && (end.isEmpty() || end.validTime()) &&
                    (start.isEmpty() || end.isEmpty() || validClockRange)
            val validDate = this.date == null || parseCampusDate(this.date)?.dayOfWeek?.value == weekday
            weekday in 1..7 && validDate && room.length <= 80 && (if (periodSpan == null) validClockRange else validSpan)
        }

        is CampusCardContent.Checklist -> {
            items.size in 1..12 && items.all { it.label.validLabel() } && items.map { it.label.trim() }.distinct().size == items.size
        }

        CampusCardContent.Countdown -> {
            date != null
        }

        is CampusCardContent.CalendarEvent -> {
            date != null && location.length <= 100 && (endTime == null || (time != null && endTime.validTime() && endTime > time))
        }

        is CampusCardContent.Parcel -> {
            carrier.length <= 40 && pickupPoint.length <= 100 && pickupCode.length <= 40
        }

        is CampusCardContent.Comparison -> {
            columns.size in 2..4 && columns.all { it.validLabel(40) } && columns.map { it.trim() }.distinct().size == columns.size &&
                rows.size in 1..8 &&
                rows.all { row ->
                    row.label.validLabel(40) && row.values.size == columns.size && row.values.all { it.validLabel(80) }
                }
        }

        is CampusCardContent.BarChart -> {
            unit.length <= 20 && points.size in 1..8 &&
                points.all {
                    it.label.validLabel(40) && it.value in -MAX_VALUE..MAX_VALUE
                }
        }

        is CampusCardContent.Goal -> {
            unit.length <= 20 && current in 0.0..MAX_VALUE && target in MIN_TARGET..MAX_VALUE
        }

        is CampusCardContent.Timeline -> {
            steps.size in 1..8 && steps.all { it.label.validLabel() && it.detail.length <= 100 }
        }
    }

private fun String.validLabel(max: Int = 80): Boolean = isNotBlank() && length <= max

private fun String.validTime(): Boolean = minutesOfDay(this) != null

internal fun parseCampusDate(date: String): LocalDate? =
    try {
        LocalDate.parse(date).takeIf { date.length == 10 && it.toString() == date }
    } catch (_: DateTimeException) {
        null
    }

private val cardFields = setOf("title", "detail", "date", "time", "content", "completed")
private val contentJson = Json(encoJson) { ignoreUnknownKeys = false }
private const val MAX_VALUE = 1e12
private const val MIN_TARGET = 1e-6
