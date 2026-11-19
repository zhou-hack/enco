package xyz.her3.enco.core.campus

import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

sealed interface ScreenshotScheduleResult {
    data class Draft(
        val card: CampusCard,
    ) : ScreenshotScheduleResult

    data object NoEvent : ScreenshotScheduleResult
}

class ScreenshotScheduleExtractor(
    private val model: LlmClient,
) {
    suspend fun recognize(
        imageUrl: String,
        now: ZonedDateTime,
    ): ScreenshotScheduleResult? {
        val input =
            buildJsonObject {
                put("today", now.toLocalDate().toString())
                put(
                    "local_time",
                    now
                        .toLocalTime()
                        .withSecond(0)
                        .withNano(0)
                        .toString(),
                )
                put("time_zone", now.zone.id)
            }.toString()
        val reply = StringBuilder()
        var tooLong = false
        model
            .stream(
                listOf(LlmMessage(LlmRole.SYSTEM, prompt), LlmMessage(LlmRole.USER, listOf(LlmPart.Text(input), LlmPart.Image(imageUrl)))),
            ).takeWhile { chunk ->
                tooLong = chunk.length > 12_000 - reply.length
                !tooLong
            }.collect { reply.append(it) }
        if (tooLong) return null
        val root = decodeAgentReply<JsonObject>(reply.toString()) ?: return null
        if (root.keys != setOf("event")) return null
        if (root["event"] == JsonNull) return ScreenshotScheduleResult.NoEvent
        val event = root["event"] as? JsonObject ?: return null
        if (event.keys.any { it !in fields } || event.values.any { it != JsonNull && it.stringValue() == null }) return null
        val title = event["title"].stringValue() ?: return null
        val date = event["date"].stringValue() ?: return null
        val content = CampusCardContent.CalendarEvent(event["location"].stringValue().orEmpty().trim(), event["endTime"].stringValue())
        val card =
            createCampusCard(
                buildJsonObject {
                    put("title", title)
                    put("date", date)
                    event["time"].stringValue()?.let { put("time", it) }
                    event["detail"].stringValue()?.let { put("detail", it) }
                    put("content", encoJson.encodeToJsonElement<CampusCardContent>(content))
                },
            ) ?: return null
        return ScreenshotScheduleResult.Draft(card)
    }

    private companion object {
        val fields = setOf("title", "date", "time", "endTime", "location", "detail")
        val prompt = checkNotNull(ScreenshotScheduleExtractor::class.java.getResource("/prompts/screenshot-schedule.md")).readText()
    }
}
