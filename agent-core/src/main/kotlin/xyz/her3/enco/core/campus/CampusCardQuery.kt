package xyz.her3.enco.core.campus

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.agentReply
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

class CampusCardQuery(
    private val model: LlmClient,
) {
    suspend fun answer(
        question: String,
        scope: CampusCardScope,
        cards: List<CampusCard>,
        now: ZonedDateTime,
    ): String? {
        val today = now.toLocalDate()
        val input =
            buildJsonObject {
                put("question", question)
                put("scope", scope.name.lowercase())
                put("now", now.toString())
                put("cards", encoJson.encodeToJsonElement(scope.select(cards, today).map { it.copy(document = null) }))
            }.toString()
        val reply = decodeAgentReply<JsonObject>(model.agentReply(prompt, input)) ?: return null
        if (reply.keys != setOf("answer")) return null
        return reply["answer"].stringValue()?.trim()?.takeIf { it.length in 1..1200 }
    }

    private companion object {
        val prompt = checkNotNull(CampusCardQuery::class.java.getResource("/prompts/campus-card-query.md")).readText()
    }
}
