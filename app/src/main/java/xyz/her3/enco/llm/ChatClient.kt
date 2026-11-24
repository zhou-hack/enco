package xyz.her3.enco.llm

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import xyz.her3.enco.core.agent.PhoneTaskTool
import xyz.her3.enco.core.api.LlmMessage
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.campus.CampusCardTool
import xyz.her3.enco.core.protocol.encoJson
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class ModelConfig(
    val endpoint: HttpUrl,
    val model: String,
    val apiKey: String,
) {
    val usesResponses: Boolean get() = endpoint.encodedPath.endsWith("/responses")
}

@Serializable
internal data class ChatMessage(
    val role: String,
    val content: String?,
    @SerialName("tool_calls") val toolCalls: List<ChatToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("reasoning_content") val reasoning: String? = null,
    @Transient val responseItems: List<JsonObject>? = null,
)

@Serializable
internal data class ChatToolCall(
    val id: String,
    val type: String,
    val function: ChatFunctionCall,
)

@Serializable
internal data class ChatFunctionCall(
    val name: String,
    val arguments: String,
)

@Serializable
internal data class ChatTool(
    val type: String,
    val function: FunctionDefinition,
) {
    companion object {
        val PHONE_CONTROL =
            ChatTool("function", FunctionDefinition(PhoneTaskTool.NAME, "在用户授权后执行本次手机任务", PhoneTaskTool.parameters))
        val CAMPUS_CARD =
            ChatTool("function", FunctionDefinition(CampusCardTool.NAME, "把结构化数据渲染成聊天卡片", CampusCardTool.parameters))
        val QUERY_CAMPUS_BOARD =
            ChatTool(
                "function",
                FunctionDefinition(CampusCardTool.QUERY_NAME, "只读查询 enco 本机的最新待办、日程、快递、课表及其他看板记录", CampusCardTool.queryParameters),
            )
        val EDIT_CAMPUS_BOARD =
            ChatTool(
                "function",
                FunctionDefinition(
                    CampusCardTool.EDIT_NAME,
                    "按最新用户消息新增、修改或删除 enco 看板记录",
                    buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {})
                        put("additionalProperties", false)
                    },
                ),
            )
        val OPEN_TASK_RESULT =
            ChatTool(
                "function",
                FunctionDefinition(
                    "open_task_result",
                    "返回 enco 查看本次任务的聊天结果",
                    buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {})
                        put("additionalProperties", false)
                    },
                ),
            )
    }
}

@Serializable
internal data class FunctionDefinition(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

internal enum class ChatFailure {
    UNAUTHORIZED,
    RATE_LIMITED,
    ENDPOINT,
    HTTP,
    NETWORK,
    TIMEOUT,
    INVALID_RESPONSE,
    EMPTY_RESPONSE,
    INCOMPLETE_RESPONSE,
}

internal class ChatException(
    val reason: ChatFailure,
    val status: Int? = null,
) : IOException(reason.name)

internal data class ModelStreamPacket<T>(
    val value: T? = null,
    val hasOutput: Boolean = false,
    val progress: Boolean = hasOutput,
    val complete: Boolean = false,
)

internal fun chatEndpoint(
    input: String,
    migrateLegacy: Boolean = false,
): HttpUrl? {
    val url = compatibleApiUrl(input) ?: return null
    val path = url.encodedPath.trimEnd('/')
    val endpoint =
        when {
            path.endsWith("/audio/transcriptions") -> return null
            path.endsWith("/chat/completions") -> if (migrateLegacy) path.removeSuffix("/chat/completions") + "/responses" else path
            path.endsWith("/responses") -> path
            else -> "${path.ifEmpty { "/v1" }}/responses"
        }
    return url.newBuilder().encodedPath(endpoint).build()
}

internal fun HttpUrl.modelApiBase(): HttpUrl {
    val path =
        if (encodedPath.endsWith(
                "/responses",
            )
        ) {
            encodedPath.removeSuffix("/responses")
        } else {
            encodedPath.removeSuffix("/chat/completions")
        }
    return newBuilder().encodedPath(path.ifEmpty { "/" }).build()
}

internal fun transcriptionEndpoint(input: String): HttpUrl? {
    val url = compatibleApiUrl(input) ?: return null
    val path = url.encodedPath.trimEnd('/')
    if (path.endsWith("/chat/completions") || path.endsWith("/responses")) return null
    if (path.endsWith("/audio/transcriptions")) return url.newBuilder().encodedPath(path).build()
    return url.newBuilder().encodedPath("${path.ifEmpty { "/v1" }}/audio/transcriptions").build()
}

private fun compatibleApiUrl(input: String): HttpUrl? {
    val url = input.trim().toHttpUrlOrNull() ?: return null
    if (!url.isHttps && url.host !in setOf("127.0.0.1", "localhost")) return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    return url
}

internal class ChatClient(
    private val firstTokenTimeoutMillis: Long = 60_000,
    private val rateLimitDelayMillis: Long = 1_000,
) {
    private val events =
        EventSources.createFactory(
            OkHttpClient
                .Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build(),
        )

    fun stream(
        config: ModelConfig,
        messages: List<ChatMessage>,
    ): Flow<String> =
        if (config.usesResponses) {
            streamResponsesText(config, ResponsesProtocol.input(messages))
        } else {
            streamChatCompletionsText(config, messages.map { RequestMessage(it.role, JsonPrimitive(it.content)) })
        }

    private fun streamChatCompletionsText(
        config: ModelConfig,
        messages: List<RequestMessage>,
    ): Flow<String> =
        streamChatCompletions(
            config,
            messages,
        ).mapNotNull { it.delta?.content?.takeIf(String::isNotEmpty) }

    suspend fun chat(
        config: ModelConfig,
        messages: List<ChatMessage>,
        tool: ChatTool?,
        onText: (String) -> Unit,
    ): ChatMessage = chat(config, messages, listOfNotNull(tool), onText)

    suspend fun chat(
        config: ModelConfig,
        messages: List<ChatMessage>,
        tools: List<ChatTool>,
        onText: (String) -> Unit,
    ): ChatMessage {
        if (config.usesResponses) {
            return responsesChat(config, ResponsesProtocol.input(messages), tools, retainReasoning = true) { onText(it) }
        }
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val arguments = StringBuilder()
        var call: ToolDelta? = null
        var finishReason: String? = null
        streamChatCompletions(
            config,
            messages.map {
                RequestMessage(it.role, it.content?.let(::JsonPrimitive) ?: JsonNull, it.toolCalls, it.toolCallId, it.reasoning)
            },
            tools.takeIf { it.isNotEmpty() },
        ).collect { choice ->
            if (choice.finishReason != null) finishReason = choice.finishReason
            choice.delta?.content?.takeIf(String::isNotEmpty)?.let {
                content.append(it)
                onText(it)
            }
            choice.delta?.reasoning?.let(reasoning::append)
            for (delta in choice.delta?.toolCalls.orEmpty()) {
                if (tools.isEmpty() || delta.index != 0 || (call != null && delta.id != null && delta.id != call?.id)) {
                    throw ChatException(ChatFailure.INVALID_RESPONSE)
                }
                if (call == null) call = delta
                val first = checkNotNull(call)
                if ((delta.type != null && delta.type != first.type) ||
                    (delta.function?.name != null && delta.function.name != first.function?.name)
                ) {
                    throw ChatException(ChatFailure.INVALID_RESPONSE)
                }
                val part = delta.function?.arguments.orEmpty()
                if (arguments.length + part.length > 4096) throw ChatException(ChatFailure.INVALID_RESPONSE)
                arguments.append(part)
            }
        }
        val completedCall =
            call?.let {
                val id = it.id?.takeIf { id -> id.length in 1..256 && id.none(Char::isWhitespace) }
                val name = it.function?.name
                if (finishReason != "tool_calls" || id == null || name == null ||
                    tools.none { tool -> tool.function.name == name } || it.type != "function"
                ) {
                    throw ChatException(ChatFailure.INVALID_RESPONSE)
                }
                ChatToolCall(id, it.type, ChatFunctionCall(name, arguments.toString()))
            }
        if (completedCall == null && (finishReason == "tool_calls" || content.isEmpty())) {
            throw ChatException(ChatFailure.INVALID_RESPONSE)
        }
        return ChatMessage(
            "assistant",
            content.toString().takeIf(String::isNotEmpty),
            toolCalls = completedCall?.let(::listOf),
            reasoning = reasoning.toString().takeIf(String::isNotEmpty),
        )
    }

    fun streamLlm(
        config: ModelConfig,
        messages: List<LlmMessage>,
    ): Flow<String> {
        if (config.usesResponses) return streamResponsesText(config, ResponsesProtocol.llmInput(messages))
        return streamChatCompletionsText(
            config,
            messages.map { message ->
                val content =
                    (message.parts.singleOrNull() as? LlmPart.Text)?.let { JsonPrimitive(it.text) }
                        ?: buildJsonArray {
                            message.parts.forEach { part ->
                                when (part) {
                                    is LlmPart.Text -> {
                                        add(
                                            buildJsonObject {
                                                put("type", "text")
                                                put("text", part.text)
                                            },
                                        )
                                    }

                                    is LlmPart.Image -> {
                                        add(
                                            buildJsonObject {
                                                put("type", "image_url")
                                                put("image_url", buildJsonObject { put("url", part.url) })
                                            },
                                        )
                                    }
                                }
                            }
                        }
                RequestMessage(message.role.name.lowercase(), content)
            },
        )
    }

    fun streamImage(
        config: ModelConfig,
        system: String,
        prompt: String,
        imageUrl: String,
    ): Flow<String> =
        streamLlm(
            config,
            listOf(
                LlmMessage(LlmRole.SYSTEM, system),
                LlmMessage(LlmRole.USER, listOf(LlmPart.Text(prompt), LlmPart.Image(imageUrl))),
            ),
        )

    private fun streamResponsesText(
        config: ModelConfig,
        input: List<JsonObject>,
    ): Flow<String> =
        flow {
            responsesChat(config, input, emptyList(), retainReasoning = false) { emit(it) }
        }

    private suspend fun responsesChat(
        config: ModelConfig,
        input: List<JsonObject>,
        tools: List<ChatTool>,
        retainReasoning: Boolean,
        onText: suspend (String) -> Unit,
    ): ChatMessage {
        val streamed = StringBuilder()
        var result: ChatMessage? = null
        val payload = ResponsesProtocol.request(config.model, input, tools, retainReasoning)
        streamRequest(config, payload, requiresCompletion = true, ResponsesProtocol::decode).collect { event ->
            when (event) {
                is ResponsesEvent.Text -> {
                    streamed.append(event.delta)
                    onText(event.delta)
                }

                is ResponsesEvent.Completed -> {
                    val completed = ResponsesProtocol.completedMessage(event.output, tools)
                    val content = completed.content.orEmpty()
                    if (!content.startsWith(streamed)) throw ChatException(ChatFailure.INVALID_RESPONSE)
                    if (content.length > streamed.length) onText(content.substring(streamed.length))
                    result = completed
                }
            }
        }
        return result ?: throw ChatException(ChatFailure.INCOMPLETE_RESPONSE)
    }

    private fun streamChatCompletions(
        config: ModelConfig,
        messages: List<RequestMessage>,
        tools: List<ChatTool>? = null,
    ): Flow<Choice> {
        val payload = encoJson.encodeToString(ChatRequest(config.model, messages, stream = true, tools = tools))
        val conversation = tools != null || messages.any { it.toolCallId != null }
        return streamRequest(config, payload, requiresCompletion = false) { data -> decodeChatCompletion(data, conversation) }
    }

    private fun decodeChatCompletion(
        data: String,
        conversation: Boolean,
    ): ModelStreamPacket<Choice> {
        val chunk =
            try {
                encoJson.decodeFromString<ChatChunk>(data)
            } catch (_: SerializationException) {
                throw ChatException(ChatFailure.INVALID_RESPONSE)
            }
        if (chunk.error != null || chunk.choices == null) throw ChatException(ChatFailure.INVALID_RESPONSE)
        val choice = chunk.choices.firstOrNull { it.index == 0 } ?: return ModelStreamPacket()
        val delta = choice.delta
        val hasText = !delta?.content.isNullOrEmpty()
        val hasOutput = hasText || (conversation && !delta?.toolCalls.isNullOrEmpty())
        return ModelStreamPacket(
            value = choice.takeIf { conversation || hasText },
            hasOutput = hasOutput,
            progress = hasOutput || (conversation && !delta?.reasoning.isNullOrEmpty()),
        )
    }

    private fun <T> streamRequest(
        config: ModelConfig,
        payload: String,
        requiresCompletion: Boolean,
        decode: (String) -> ModelStreamPacket<T>,
    ): Flow<T> {
        val request =
            Request
                .Builder()
                .url(config.endpoint)
                .header("Accept", "text/event-stream")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .apply { if (config.apiKey.isNotEmpty()) header("Authorization", "Bearer ${config.apiKey}") }
                .build()

        return flow {
            var receivedOutput = false
            readEvents(request, requiresCompletion, decode)
                .onEach { receivedOutput = true }
                .retryWhen { failure, attempt ->
                    val reason = (failure as? ChatException)?.reason
                    val retryable =
                        !receivedOutput &&
                            (reason == ChatFailure.RATE_LIMITED || reason == ChatFailure.NETWORK || reason == ChatFailure.TIMEOUT)
                    if (attempt == 0L && retryable) {
                        delay(rateLimitDelayMillis)
                        true
                    } else {
                        false
                    }
                }.collect { emit(it) }
        }
    }

    private fun <T> readEvents(
        request: Request,
        requiresCompletion: Boolean,
        decode: (String) -> ModelStreamPacket<T>,
    ): Flow<T> =
        callbackFlow {
            val receivedContent = AtomicBoolean()
            val timer =
                launch {
                    delay(firstTokenTimeoutMillis)
                    if (!receivedContent.get()) close(ChatException(ChatFailure.TIMEOUT))
                }

            fun complete() {
                when {
                    requiresCompletion -> close(ChatException(ChatFailure.INCOMPLETE_RESPONSE))
                    receivedContent.get() -> close()
                    else -> close(ChatException(ChatFailure.EMPTY_RESPONSE))
                }
            }

            val source =
                events.newEventSource(
                    request,
                    object : EventSourceListener() {
                        override fun onEvent(
                            eventSource: EventSource,
                            id: String?,
                            type: String?,
                            data: String,
                        ) {
                            if (data.trim() == "[DONE]") {
                                complete()
                                return
                            }
                            val packet =
                                try {
                                    decode(data)
                                } catch (error: ChatException) {
                                    close(error)
                                    return
                                }
                            if (packet.hasOutput) receivedContent.set(true)
                            if (packet.progress) timer.cancel()
                            val value = packet.value
                            if (value != null && trySend(value).isFailure) {
                                close(ChatException(ChatFailure.INVALID_RESPONSE))
                                return
                            }
                            if (packet.complete) close()
                        }

                        override fun onClosed(eventSource: EventSource) = complete()

                        override fun onFailure(
                            eventSource: EventSource,
                            t: Throwable?,
                            response: Response?,
                        ) {
                            val status = response?.code
                            val reason =
                                when (status) {
                                    401, 403 -> ChatFailure.UNAUTHORIZED
                                    404 -> ChatFailure.ENDPOINT
                                    429 -> ChatFailure.RATE_LIMITED
                                    null -> if (t is SocketTimeoutException) ChatFailure.TIMEOUT else ChatFailure.NETWORK
                                    in 200..299 -> if (t is IOException) ChatFailure.NETWORK else ChatFailure.INVALID_RESPONSE
                                    else -> ChatFailure.HTTP
                                }
                            close(ChatException(reason, status))
                        }
                    },
                )
            awaitClose {
                timer.cancel()
                source.cancel()
            }
        }.buffer(256)

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<RequestMessage>,
        val stream: Boolean,
        val tools: List<ChatTool>? = null,
    )

    @Serializable
    private data class RequestMessage(
        val role: String,
        val content: JsonElement,
        @SerialName("tool_calls") val toolCalls: List<ChatToolCall>? = null,
        @SerialName("tool_call_id") val toolCallId: String? = null,
        @SerialName("reasoning_content") val reasoning: String? = null,
    )

    @Serializable
    private data class ChatChunk(
        val choices: List<Choice>? = null,
        val error: JsonElement? = null,
    )

    @Serializable
    private data class Choice(
        val index: Int = 0,
        val delta: Delta? = null,
        @SerialName("finish_reason") val finishReason: String? = null,
    )

    @Serializable
    private data class Delta(
        val content: String? = null,
        @SerialName("reasoning_content") val reasoning: String? = null,
        @SerialName("tool_calls") val toolCalls: List<ToolDelta>? = null,
    )

    @Serializable
    private data class ToolDelta(
        val index: Int,
        val id: String? = null,
        val type: String? = null,
        val function: FunctionDelta? = null,
    )

    @Serializable
    private data class FunctionDelta(
        val name: String? = null,
        val arguments: String? = null,
    )
}
