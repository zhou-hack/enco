package xyz.her3.enco.llm

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.protocol.encoJson

internal object ResponsesProtocol {
    fun request(
        model: String,
        input: List<JsonObject>,
        tools: List<ChatTool>,
        retainReasoning: Boolean,
    ): String =
        buildJsonObject {
            put("model", model)
            put("input", JsonArray(input))
            put("stream", true)
            put("store", false)
            if (retainReasoning) put("include", buildJsonArray { add("reasoning.encrypted_content") })
            if (tools.isNotEmpty()) {
                put("parallel_tool_calls", false)
                put(
                    "tools",
                    JsonArray(
                        tools.map { tool ->
                            buildJsonObject {
                                put("type", tool.type)
                                put("name", tool.function.name)
                                put("description", tool.function.description)
                                put("parameters", tool.function.parameters)
                                put("strict", false)
                            }
                        },
                    ),
                )
            }
        }.toString()

    fun input(messages: List<ChatMessage>): List<JsonObject> =
        messages.flatMap { message ->
            message.responseItems ?: if (message.toolCallId != null) {
                listOf(
                    buildJsonObject {
                        put("type", "function_call_output")
                        put("call_id", message.toolCallId)
                        put("output", message.content.orEmpty())
                    },
                )
            } else {
                listOfNotNull(message.content?.let { text -> messageItem(message.role, JsonPrimitive(text)) }) +
                    message.toolCalls.orEmpty().map { call ->
                        buildJsonObject {
                            put("type", "function_call")
                            put("call_id", call.id)
                            put("name", call.function.name)
                            put("arguments", call.function.arguments)
                        }
                    }
            }
        }

    fun llmInput(messages: List<LlmMessage>): List<JsonObject> =
        messages.map { message ->
            val text = message.parts.singleOrNull() as? LlmPart.Text
            val content =
                text?.let { JsonPrimitive(it.text) } ?: buildJsonArray {
                    message.parts.forEach { part ->
                        add(
                            buildJsonObject {
                                when (part) {
                                    is LlmPart.Text -> {
                                        put("type", "input_text")
                                        put("text", part.text)
                                    }

                                    is LlmPart.Image -> {
                                        put("type", "input_image")
                                        put("image_url", part.url)
                                        put("detail", "auto")
                                    }
                                }
                            },
                        )
                    }
                }
            messageItem(message.role.name.lowercase(), content)
        }

    private fun messageItem(
        role: String,
        content: JsonElement,
    ): JsonObject =
        buildJsonObject {
            put("type", "message")
            put("role", if (role == "system") "developer" else role)
            put("content", content)
        }

    fun decode(data: String): ModelStreamPacket<ResponsesEvent> {
        val event =
            try {
                encoJson.parseToJsonElement(data) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
        return when (event.string("type") ?: throw ChatException(ChatFailure.INVALID_RESPONSE)) {
            "response.output_text.delta", "response.refusal.delta" -> {
                val text = event.string("delta") ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                if (text.isEmpty()) ModelStreamPacket() else ModelStreamPacket(ResponsesEvent.Text(text), hasOutput = true)
            }

            "response.output_item.added", "response.output_item.done", "response.function_call_arguments.delta",
            "response.function_call_arguments.done", "response.reasoning_summary_text.delta",
            -> {
                ModelStreamPacket(progress = true)
            }

            "response.completed" -> {
                val response = event["response"] as? JsonObject ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                if (response.string("status") != "completed") throw ChatException(ChatFailure.INVALID_RESPONSE)
                val output = response["output"] as? JsonArray ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                val items = output.map { it as? JsonObject ?: throw ChatException(ChatFailure.INVALID_RESPONSE) }
                ModelStreamPacket(ResponsesEvent.Completed(items), hasOutput = true, complete = true)
            }

            "response.incomplete" -> {
                throw ChatException(ChatFailure.INCOMPLETE_RESPONSE)
            }

            "response.failed" -> {
                throw responseError(((event["response"] as? JsonObject)?.get("error") as? JsonObject)?.string("code"))
            }

            "error" -> {
                throw responseError(event.string("code"))
            }

            else -> {
                ModelStreamPacket()
            }
        }
    }

    fun completedMessage(
        output: List<JsonObject>,
        tools: List<ChatTool>,
    ): ChatMessage {
        val calls = output.filter { it.string("type") == "function_call" }
        if (calls.size > 1) throw ChatException(ChatFailure.INVALID_RESPONSE)
        val call =
            calls.singleOrNull()?.let { item ->
                val id = item.string("call_id")?.takeIf { it.length in 1..256 && it.none(Char::isWhitespace) }
                val name = item.string("name")?.takeIf { offered -> tools.any { it.function.name == offered } }
                val arguments = item.string("arguments")?.takeIf { it.length <= 4096 && isArgumentsObject(it) }
                if (id == null || name == null || arguments == null || item.string("status")?.let { it != "completed" } == true) {
                    throw ChatException(ChatFailure.INVALID_RESPONSE)
                }
                ChatToolCall(id, "function", ChatFunctionCall(name, arguments))
            }
        val content =
            buildString {
                for (item in output.filter { it.string("type") == "message" }) {
                    if (item.string("role") != "assistant") throw ChatException(ChatFailure.INVALID_RESPONSE)
                    val parts = item["content"] as? JsonArray ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                    for (part in parts) {
                        val field = part as? JsonObject ?: throw ChatException(ChatFailure.INVALID_RESPONSE)
                        val key =
                            when (field.string("type")) {
                                "output_text" -> "text"
                                "refusal" -> "refusal"
                                else -> continue
                            }
                        append(field.string(key) ?: throw ChatException(ChatFailure.INVALID_RESPONSE))
                    }
                }
            }.takeIf(String::isNotEmpty)
        if (call == null && content == null) throw ChatException(ChatFailure.EMPTY_RESPONSE)
        val replayable =
            output.filter { item ->
                when (item.string("type")) {
                    "message", "function_call" -> true
                    "reasoning" -> !item.string("encrypted_content").isNullOrEmpty()
                    else -> false
                }
            }
        return ChatMessage("assistant", content, toolCalls = call?.let(::listOf), responseItems = replayable)
    }

    private fun responseError(code: String?): ChatException =
        ChatException(
            when (code) {
                "rate_limit_exceeded" -> ChatFailure.RATE_LIMITED
                "server_error" -> ChatFailure.HTTP
                else -> ChatFailure.INVALID_RESPONSE
            },
        )

    private fun isArgumentsObject(arguments: String): Boolean =
        try {
            encoJson.parseToJsonElement(arguments) is JsonObject
        } catch (_: SerializationException) {
            false
        }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}

internal sealed interface ResponsesEvent {
    data class Text(
        val delta: String,
    ) : ResponsesEvent

    data class Completed(
        val output: List<JsonObject>,
    ) : ResponsesEvent
}
