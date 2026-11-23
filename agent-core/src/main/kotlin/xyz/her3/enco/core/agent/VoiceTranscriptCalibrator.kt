package xyz.her3.enco.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient
import xyz.her3.enco.core.campus.CampusCardScope

enum class VoiceAction {
    OPEN,
    QUERY,
    EDIT,
    SEND,
}

data class VoiceRoute(
    val scope: CampusCardScope?,
    val action: VoiceAction,
)

data class RoutedVoiceTranscript(
    val text: String,
    val route: VoiceRoute,
)

class VoiceTranscriptCalibrator(
    private val model: LlmClient,
) {
    suspend fun check(transcript: String): String? = checkReply(transcript, false, false)?.first

    suspend fun routeHome(
        transcript: String,
        hasCampusQuestion: Boolean,
    ): RoutedVoiceTranscript? {
        val (text, reply) = checkReply(transcript, true, hasCampusQuestion) ?: return null
        return readRoute(reply)?.let { RoutedVoiceTranscript(text, it) }
    }

    private suspend fun checkReply(
        transcript: String,
        routeHome: Boolean,
        hasCampusQuestion: Boolean,
    ): Pair<String, JsonObject>? {
        if (transcript.isBlank() || transcript.length > TRANSCRIPT_LIMIT) return null
        val reply =
            request(transcript, routeHome, hasCampusQuestion, false)
                ?: request(transcript, routeHome, hasCampusQuestion, true)
                ?: return null
        val text =
            (reply["text"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                .orEmpty()
        return text
            .takeIf {
                reply["status"] == JsonPrimitive("ready") && it.isNotEmpty() && it.length <= TRANSCRIPT_LIMIT &&
                    numbers.findAll(it).map { match -> match.value }.toList() ==
                    numbers.findAll(transcript).map { match -> match.value }.toList()
            }?.let { it to reply }
    }

    private suspend fun request(
        transcript: String,
        routeHome: Boolean,
        hasCampusQuestion: Boolean,
        retry: Boolean,
    ): JsonObject? {
        val input =
            buildJsonObject {
                put("transcript", transcript)
                if (routeHome) put("route_home", true)
                if (hasCampusQuestion) put("has_campus_question", true)
                if (retry) put("format_feedback", "上一条回复格式无效，请严格按协议返回一个 JSON 对象。")
            }
        val reply = decodeAgentReply<JsonObject>(model.agentReply(prompt, input.toString())) ?: return null
        return when (reply["status"]) {
            JsonPrimitive("review") -> {
                reply.takeIf { it.keys == setOf("status") }
            }

            JsonPrimitive("ready") -> {
                val keys = if (routeHome) setOf("status", "text", "destination", "action") else setOf("status", "text")
                reply.takeIf {
                    it.keys == keys && (it["text"] as? JsonPrimitive)?.isString == true && (
                        !routeHome || readRoute(
                            it,
                        ) != null
                    )
                }
            }

            else -> {
                null
            }
        }
    }

    private fun readRoute(reply: JsonObject): VoiceRoute? {
        val action = VoiceAction.entries.firstOrNull { reply["action"] == JsonPrimitive(it.name.lowercase()) } ?: return null
        if (reply["destination"] == JsonPrimitive("chat")) {
            return VoiceRoute(null, action).takeIf { action == VoiceAction.SEND || action == VoiceAction.OPEN }
        }
        val scope = CampusCardScope.entries.firstOrNull { reply["destination"] == JsonPrimitive(it.name.lowercase()) } ?: return null
        return VoiceRoute(scope, action).takeUnless { action == VoiceAction.SEND }
    }

    private companion object {
        const val TRANSCRIPT_LIMIT = 2_000
        val prompt = checkNotNull(VoiceTranscriptCalibrator::class.java.getResource("/prompts/voice-transcript-calibrator.md")).readText()
        val numbers = Regex("\\p{Nd}+(?:[.,:/-]\\p{Nd}+)*")
    }
}
