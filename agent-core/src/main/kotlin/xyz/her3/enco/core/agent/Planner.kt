package xyz.her3.enco.core.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.api.Observation
import xyz.her3.enco.core.guard.SettingsGuard
import xyz.her3.enco.core.protocol.encoJson

@Serializable
internal data class Subgoal(
    val goal: String,
    val evidence: String,
)

class Planner(
    private val model: LlmClient,
) {
    internal suspend fun plan(
        goal: String,
        screen: Observation,
        feedback: String,
    ): List<Subgoal>? {
        var correction = ""
        repeat(3) {
            val input =
                buildJsonObject {
                    put("goal", goal)
                    put("visible_settings", screen.visibleSettings())
                    put("previous_attempt", feedback)
                    put("correction", correction)
                }
            val reply = model.agentReply(prompt, input.toString())
            val plan = decodeAgentReply<List<Subgoal>>(reply)
            if (plan != null && plan.size in 1..4 && plan.distinct().size == plan.size &&
                plan.all { it.goal.isNotBlank() && it.goal.length <= 240 && it.evidence.isNotBlank() && it.evidence.length <= 240 }
            ) {
                return plan
            }
            correction = "请按协议返回 1 到 4 个不同的子目标，每项包括 goal 和 evidence。"
        }
        return null
    }

    private companion object {
        val prompt = checkNotNull(Planner::class.java.getResource("/prompts/settings-planner.md")).readText()
    }
}

internal fun Observation.visibleSettings(): JsonArray =
    JsonArray(elements.mapNotNull { it.label.takeIf(::isSettingsEvidence) }.distinct().map(::JsonPrimitive))

internal fun isSettingsEvidence(label: String): Boolean = SettingsGuard.isPageTitle(label) || SettingsGuard.canShare(label)

internal suspend fun LlmClient.agentReply(
    system: String,
    input: String,
): String? = agentReply(system, listOf(LlmPart.Text(input)))

internal suspend fun LlmClient.agentReply(
    system: String,
    input: List<LlmPart>,
): String? {
    val reply = StringBuilder()
    return try {
        stream(listOf(LlmMessage(LlmRole.SYSTEM, system), LlmMessage(LlmRole.USER, input))).collect { chunk ->
            if (chunk.length > 8192 - reply.length) throw AgentReplyTooLong()
            reply.append(chunk)
        }
        reply.toString()
    } catch (_: AgentReplyTooLong) {
        null
    }
}

private class AgentReplyTooLong : RuntimeException()

internal inline fun <reified T> decodeAgentReply(reply: String?): T? =
    try {
        reply?.let {
            encoJson.decodeFromString<T>(
                it
                    .trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim(),
            )
        }
    } catch (_: SerializationException) {
        null
    }
