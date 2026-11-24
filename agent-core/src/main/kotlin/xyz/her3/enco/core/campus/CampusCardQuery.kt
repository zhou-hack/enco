package xyz.her3.enco.core.campus

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.agentReply
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.protocol.encoJson
import java.time.ZonedDateTime

data class CampusCardQueryResult(
    val answer: String,
    val cardIds: List<String>,
)

class CampusCardQuery(
    private val model: LlmClient,
) {
    suspend fun answer(
        question: String,
        scope: CampusCardScope,
        cards: List<CampusCard>,
        now: ZonedDateTime,
    ): String? = query(question, listOf(scope), cards, now, includeCards = false)?.answer

    suspend fun answerWithCards(
        question: String,
        scopes: List<CampusCardScope>,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        previousQuestion: String? = null,
        previousAnswer: String? = null,
    ): CampusCardQueryResult? = query(question, scopes, cards, now, includeCards = true, previousQuestion, previousAnswer)

    private suspend fun query(
        question: String,
        scopes: List<CampusCardScope>,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        includeCards: Boolean,
        previousQuestion: String? = null,
        previousAnswer: String? = null,
    ): CampusCardQueryResult? {
        val today = now.toLocalDate()
        val eligible = scopes.flatMap { it.select(cards, today) }.distinctBy(CampusCard::id)
        val input =
            buildJsonObject {
                put("question", question)
                if (includeCards) {
                    put("scopes", encoJson.encodeToJsonElement(scopes.map { it.name.lowercase() }))
                    put("include_card_ids", true)
                } else {
                    put("scope", scopes.single().name.lowercase())
                }
                put("now", now.toString())
                previousQuestion?.let { put("previous_question", it) }
                previousAnswer?.let { put("previous_answer", it) }
                put("cards", encoJson.encodeToJsonElement(eligible.map { it.copy(document = null) }))
            }.toString()
        val eligibleIds = eligible.map(CampusCard::id).toSet()
        var correction = ""
        repeat(if (includeCards) 2 else 1) {
            val reply = decodeAgentReply<JsonObject>(model.agentReply(prompt + correction, input))
            if (reply != null) parse(reply, includeCards, eligibleIds)?.let { return it }
            correction = "\n请只返回符合协议的 JSON 对象，card_ids 只能包含输入 cards 中原样复制的 ID。"
        }
        return null
    }

    private fun parse(
        reply: JsonObject,
        includeCards: Boolean,
        eligibleIds: Set<String>,
    ): CampusCardQueryResult? {
        if (reply.keys != if (includeCards) setOf("answer", "card_ids") else setOf("answer")) return null
        val answer = reply["answer"].stringValue()?.trim()?.takeIf { it.length in 1..1200 } ?: return null
        if (!includeCards) return CampusCardQueryResult(answer, emptyList())
        val ids = (reply["card_ids"] as? JsonArray) ?: return null
        val selected = ids.map { it.stringValue()?.takeIf(eligibleIds::contains) ?: return null }
        return CampusCardQueryResult(answer, selected.distinct())
    }

    private companion object {
        val prompt = checkNotNull(CampusCardQuery::class.java.getResource("/prompts/campus-card-query.md")).readText()
    }
}
