package xyz.her3.enco.core.campus

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.agentReply
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.UUID

class CampusCardEditor(
    private val model: LlmClient,
) {
    suspend fun decide(
        instruction: String,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        previousInstruction: String? = null,
        previousQuestion: String? = null,
    ): CampusCardDecision? {
        val input =
            buildJsonObject {
                put("instruction", instruction)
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
                put("week_ends_on", now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).toString())
                previousInstruction?.let { put("previous_instruction", it) }
                previousQuestion?.let { put("previous_question", it) }
                put("cards", encoJson.encodeToJsonElement(cards))
            }.toString()
        var correction = ""
        repeat(3) {
            val reply = decodeAgentReply<JsonObject>(model.agentReply(prompt, input + correction))
            reply?.let { parseDecision(it, cards) }?.let { return it }
            correction = "\n上一条回复的操作、字段、日期或目标 ID 无效。请按协议返回一个 JSON 对象。"
        }
        return null
    }

    private fun parseDecision(
        reply: JsonObject,
        cards: List<CampusCard>,
    ): CampusCardDecision? {
        val op = reply["op"].stringValue()
        val id = reply["id"].stringValue()
        val fields = reply["fields"] as? JsonObject
        return when {
            op == "create" && reply.keys == setOf("op", "fields") && fields != null -> {
                merge(CampusCard(UUID.randomUUID().toString(), ""), fields)?.let(CampusCardChange::Create)
            }

            op == "update" && reply.keys == setOf("op", "id", "fields") && fields != null -> {
                val card = cards.singleOrNull { it.id == id } ?: return null
                merge(card, fields)?.let { CampusCardChange.Update(card, it) }
            }

            op == "delete" && reply.keys == setOf("op", "id") -> {
                cards.singleOrNull { it.id == id }?.let(CampusCardChange::Delete)
            }

            op == "clarify" && reply.keys == setOf("op", "question") -> {
                reply["question"]
                    .stringValue()
                    ?.trim()
                    ?.takeIf { it.length in 1..160 }
                    ?.let(CampusCardDecision::Clarify)
            }

            else -> {
                null
            }
        }
    }

    private fun merge(
        card: CampusCard,
        fields: JsonObject,
    ): CampusCard? {
        if (fields.isEmpty() || fields.keys.any { it !in cardFields }) return null
        if (fields.any { (key, value) -> value.stringValue() == null && !(value == JsonNull && key in nullableFields) }) {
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
        if (title.length !in 1..80 || detail.length > 240 || (date == null && time != null)) return null
        try {
            if (date != null && LocalDate.parse(date).toString() != date) return null
            if (time != null && LocalTime.parse(time).toString() != time) return null
        } catch (_: DateTimeException) {
            return null
        }
        if ((date != null && date.length != 10) || (time != null && time.length != 5)) return null
        return card.copy(title = title, detail = detail, date = date, time = time)
    }

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        val prompt = checkNotNull(CampusCardEditor::class.java.getResource("/prompts/campus-card-editor.md")).readText()
        val cardFields = setOf("title", "detail", "date", "time")
        val nullableFields = setOf("date", "time")
    }
}
