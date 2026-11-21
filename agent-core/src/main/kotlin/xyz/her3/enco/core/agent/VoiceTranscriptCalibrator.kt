package xyz.her3.enco.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmClient

class VoiceTranscriptCalibrator(
    private val model: LlmClient,
) {
    suspend fun check(transcript: String): String? {
        if (transcript.isBlank() || transcript.length > TRANSCRIPT_LIMIT) return null
        val reply = request(transcript, null) ?: request(transcript, "上一条回复格式无效，请严格按协议返回一个 JSON 对象。") ?: return null
        val text =
            (reply["text"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
                ?.trim()
                .orEmpty()
        return text.takeIf {
            reply["status"] == JsonPrimitive("ready") && it.isNotEmpty() && it.length <= TRANSCRIPT_LIMIT &&
                numbers.findAll(it).map { match -> match.value }.toList() ==
                numbers.findAll(transcript).map { match -> match.value }.toList()
        }
    }

    private suspend fun request(
        transcript: String,
        feedback: String?,
    ): JsonObject? {
        val input =
            buildJsonObject {
                put("transcript", transcript)
                if (feedback != null) put("format_feedback", feedback)
            }
        val reply = decodeAgentReply<JsonObject>(model.agentReply(prompt, input.toString())) ?: return null
        return when (reply["status"]) {
            JsonPrimitive("review") -> reply.takeIf { it.keys == setOf("status") }

            JsonPrimitive(
                "ready",
            ),
            -> reply.takeIf { it.keys == setOf("status", "text") && (it["text"] as? JsonPrimitive)?.isString == true }

            else -> null
        }
    }

    private companion object {
        const val TRANSCRIPT_LIMIT = 2_000
        val prompt = checkNotNull(VoiceTranscriptCalibrator::class.java.getResource("/prompts/voice-transcript-calibrator.md")).readText()
        val numbers = Regex("\\p{Nd}+(?:[.,:/-]\\p{Nd}+)*")
    }
}
