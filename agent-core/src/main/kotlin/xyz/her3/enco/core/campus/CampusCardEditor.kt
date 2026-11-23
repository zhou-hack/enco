package xyz.her3.enco.core.campus

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import xyz.her3.enco.core.agent.agentReply
import xyz.her3.enco.core.agent.decodeAgentReply
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.guard.CampusDeleteGuard
import xyz.her3.enco.core.protocol.encoJson
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

class CampusCardEditor(
    private val model: LlmClient,
) {
    suspend fun decide(
        instruction: String,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        previousInstruction: String? = null,
        previousQuestion: String? = null,
        scope: CampusCardScope = CampusCardScope.BOARD,
        periods: List<CoursePeriod> = defaultCoursePeriods,
        voiceInput: Boolean = false,
    ): CampusCardDecision? = decide(instruction, cards, now, previousInstruction, previousQuestion, scope, periods, voiceInput, null)

    suspend fun decideImage(
        instruction: String,
        imageUrl: String,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        periods: List<CoursePeriod>,
    ): CampusCardDecision? = decide(instruction, cards, now, null, null, CampusCardScope.BOARD, periods, false, imageUrl)

    private suspend fun decide(
        instruction: String,
        cards: List<CampusCard>,
        now: ZonedDateTime,
        previousInstruction: String?,
        previousQuestion: String?,
        scope: CampusCardScope,
        periods: List<CoursePeriod>,
        voiceInput: Boolean,
        imageUrl: String?,
    ): CampusCardDecision? {
        val eligible = scope.select(cards, now.toLocalDate())
        val allowDelete = CampusDeleteGuard.allows(instruction, previousInstruction, previousQuestion)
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
                if (scope != CampusCardScope.BOARD) put("scope", scope.name.lowercase())
                if (voiceInput) put("voice_input", true)
                if (scope == CampusCardScope.BOARD || scope == CampusCardScope.COURSE) {
                    put("course_periods", encoJson.encodeToJsonElement(periods))
                }
            }
        val withCards by lazy { JsonObject(input + ("cards" to encoJson.encodeToJsonElement(eligible.map { it.copy(document = null) }))) }
        var hasBoard = imageUrl == null
        var correction = ""
        repeat(if (imageUrl == null || instruction.isBlank()) 3 else 4) {
            val message = if (hasBoard) withCards.toString() else input.toString()
            val reply =
                if (imageUrl == null) {
                    decodeAgentReply<JsonObject>(model.agentReply(prompt, message + correction))
                } else {
                    model.recognizeCampusImage(prompt + "\n\n" + imagePrompt, message + correction, imageUrl)
                }
            if (imageUrl != null && !hasBoard && instruction.isNotBlank() &&
                reply?.keys == setOf("op") && reply["op"].stringValue() == "board_context"
            ) {
                hasBoard = true
                correction = ""
                return@repeat
            }
            val visibleCards = if (hasBoard) eligible else emptyList()
            val decision =
                reply?.let {
                    if (imageUrl != null && it.keys == setOf("op", "answer") && it["op"].stringValue() == "answer") {
                        it["answer"]
                            .stringValue()
                            ?.trim()
                            ?.takeIf { answer -> answer.length in 1..6000 }
                            ?.let(CampusCardDecision::Answer)
                    } else {
                        parseDecision(
                            it,
                            visibleCards,
                            periods,
                            if (imageUrl !=
                                null
                            ) {
                                MAX_IMAGE_BATCH_SIZE
                            } else {
                                MAX_BATCH_SIZE
                            },
                            allowDelete,
                        )
                    }
                }
            if (decision is CampusCardDecision.Clarify || (decision != null && scope == CampusCardScope.BOARD)) return decision
            if (decision is CampusCardChange) {
                val next = decision.applyTo(eligible)
                if (next != null && scope.select(next, now.toLocalDate()).size == next.size) return decision
            }
            correction = "\n上一条回复的操作、字段、日期或目标 ID 无效。请按协议返回一个 JSON 对象。"
        }
        return null
    }

    private fun parseDecision(
        reply: JsonObject,
        cards: List<CampusCard>,
        periods: List<CoursePeriod>,
        maxBatchSize: Int,
        allowDelete: Boolean,
    ): CampusCardDecision? {
        if (reply.keys == setOf("op", "question") && reply["op"].stringValue() == "clarify") {
            return reply["question"]
                .stringValue()
                ?.trim()
                ?.takeIf { it.length in 1..160 }
                ?.let(CampusCardDecision::Clarify)
        }
        if (reply.keys == setOf("op", "operations") && reply["op"].stringValue() == "batch") {
            val operations = reply["operations"] as? JsonArray ?: return null
            if (operations.size !in 2..maxBatchSize) return null
            var remaining = cards
            val changes =
                operations.map { operation ->
                    val change = parseChange(operation as? JsonObject ?: return null, remaining, periods, allowDelete) ?: return null
                    remaining = change.applyTo(remaining) ?: return null
                    change
                }
            return CampusCardChange.Batch(changes)
        }
        return parseChange(reply, cards, periods, allowDelete)
    }

    private fun parseChange(
        reply: JsonObject,
        cards: List<CampusCard>,
        periods: List<CoursePeriod>,
        allowDelete: Boolean,
    ): CampusCardChange? {
        val op = reply["op"].stringValue()
        val id = reply["id"].stringValue()
        val fields = reply["fields"] as? JsonObject
        return when {
            op == "create" && reply.keys == setOf("op", "fields") && fields != null -> {
                createCampusCard(fields)?.takeIf { it.hasCourseRows(periods) }?.let(CampusCardChange::Create)
            }

            op == "update" && reply.keys == setOf("op", "id", "fields") && fields != null -> {
                val card = cards.singleOrNull { it.id == id } ?: return null
                mergeCampusCard(card, fields)?.takeIf { it.hasCourseRows(periods) }?.let { CampusCardChange.Update(card, it) }
            }

            allowDelete && op == "delete" && reply.keys == setOf("op", "id") -> {
                cards.singleOrNull { it.id == id }?.let(CampusCardChange::Delete)
            }

            else -> {
                null
            }
        }
    }

    private companion object {
        const val MAX_BATCH_SIZE = 20
        const val MAX_IMAGE_BATCH_SIZE = 168
        val prompt = checkNotNull(CampusCardEditor::class.java.getResource("/prompts/campus-card-editor.md")).readText()
        val imagePrompt = checkNotNull(CampusCardEditor::class.java.getResource("/prompts/campus-image-command.md")).readText()
    }
}
