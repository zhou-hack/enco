package xyz.her3.enco.core.campus

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

data class ScreenshotCampusDraft(
    val timetable: CourseImportBatch?,
    val cards: List<CampusCard>,
    val unreadable: Int,
) {
    val isEmpty: Boolean get() = timetable?.courses.isNullOrEmpty() && cards.isEmpty()
}

class ScreenshotCampusExtractor(
    private val model: LlmClient,
) {
    suspend fun recognize(
        imageUrl: String,
        now: ZonedDateTime,
        periods: List<CoursePeriod>,
    ): ScreenshotCampusDraft? = recognize(listOf(imageUrl), now, periods)

    suspend fun recognize(
        imageUrls: List<String>,
        now: ZonedDateTime,
        periods: List<CoursePeriod>,
    ): ScreenshotCampusDraft? {
        if (imageUrls.isEmpty()) return null
        val slots = validatedCoursePeriods(periods) ?: return null
        val input =
            buildJsonObject {
                put("today", now.toLocalDate().toString())
                put("time_zone", now.zone.id)
                put("periods", encoJson.encodeToJsonElement(slots))
            }.toString()
        val root = model.recognizeCampusImages(prompt, input, imageUrls) ?: return null
        if (root.keys - "tasks" != fields) return null
        val timetable =
            when (val value = root["timetable"]) {
                JsonNull -> null
                is JsonObject -> parseCourseImage(value, slots) ?: return null
                else -> return null
            }
        val events = root["events"] as? JsonArray ?: return null
        val parcels = root["parcels"] as? JsonArray ?: return null
        val tasks = root["tasks"]?.let { it as? JsonArray ?: return null }.orEmpty()
        if (events.size > MAX_CARD_COUNT || parcels.size > MAX_CARD_COUNT || tasks.size > MAX_CARD_COUNT) return null
        val cards =
            events.mapNotNull { (it as? JsonObject)?.toEvent() } +
                parcels.mapNotNull { (it as? JsonObject)?.toParcel() } +
                tasks.mapNotNull { (it as? JsonObject)?.toTask() }
        val unreadable = events.size + parcels.size + tasks.size - cards.size + (timetable?.unreadable ?: 0)
        return ScreenshotCampusDraft(timetable, cards, unreadable)
    }

    private fun JsonObject.toEvent(): CampusCard? {
        if (!hasTextFields(eventFields) || this["date"].stringValue() == null) return null
        val event = CampusCardContent.CalendarEvent(this["location"].stringValue().orEmpty().trim(), this["endTime"].stringValue())
        return toCard(event)
    }

    private fun JsonObject.toParcel(): CampusCard? {
        if (!hasTextFields(parcelFields)) return null
        val parcel =
            CampusCardContent.Parcel(
                this["carrier"].stringValue().orEmpty().trim(),
                this["pickupPoint"].stringValue().orEmpty().trim(),
                this["pickupCode"].stringValue().orEmpty().trim(),
            )
        return toCard(parcel)
    }

    private fun JsonObject.toTask(): CampusCard? {
        if (!hasTextFields(taskFields)) return null
        val title = this["title"].stringValue()?.trim() ?: return null
        val checklist = if (this["date"].stringValue() == null) CampusCardContent.Checklist(listOf(CheckItem(title))) else null
        return toCard(checklist)
    }

    private fun JsonObject.toCard(content: CampusCardContent?): CampusCard? {
        val title = this["title"].stringValue() ?: return null
        return createCampusCard(
            buildJsonObject {
                put("title", title)
                for (key in sharedFields) this@toCard[key].stringValue()?.let { put(key, it) }
                if (content != null) put("content", encoJson.encodeToJsonElement<CampusCardContent>(content))
            },
        )
    }

    private fun JsonObject.hasTextFields(allowed: Set<String>): Boolean =
        keys.all { it in allowed } && values.all { it == JsonNull || it.stringValue() != null }

    private companion object {
        const val MAX_CARD_COUNT = 20
        val fields = setOf("timetable", "events", "parcels")
        val sharedFields = setOf("date", "time", "detail")
        val eventFields = sharedFields + setOf("title", "endTime", "location")
        val parcelFields = setOf("title", "carrier", "pickupPoint", "pickupCode", "detail")
        val taskFields = sharedFields + "title"
        val prompt = campusImagePrompt("screenshot-campus")
    }
}
