package xyz.her3.enco.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import xyz.her3.enco.core.protocol.encoJson

class ResponsesClientTest {
    private val messages = listOf(ChatMessage("system", "用中文回答"), ChatMessage("user", "你好"))
    private val client = ChatClient(rateLimitDelayMillis = 0)

    @Test
    fun streamsTextDeltasOnceAndUsesTheResponsesRequestSchema() =
        MockWebServer().use { server ->
            server.start()
            server.enqueue(sse(event("response.created") + delta("你") + delta("好") + completed(message("你好"))))
            assertEquals(listOf("你", "好"), runBlocking { client.stream(config(server), messages).toList() })

            val request = server.takeRequest()
            assertEquals("/v1/responses", request.url.encodedPath)
            assertEquals("Bearer sample-key", request.headers["Authorization"])
            val json = parse(request.body!!.utf8())
            assertEquals(JsonPrimitive(true), json["stream"])
            assertEquals(JsonPrimitive(false), json["store"])
            assertFalse("messages" in json)
            assertEquals(listOf("developer", "user"), json.getValue("input").jsonArray.map { it.jsonObject.text("role") })
        }

    @Test
    fun returnsOnlyCompletedOfferedToolCallsAndReplaysReasoningAndCallId() =
        MockWebServer().use { server ->
            server.start()
            val tool = ChatTool.QUERY_CAMPUS_BOARD
            val reasoning = """{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"opaque"}"""
            val unstoredReasoning = """{"type":"reasoning","id":"rs_2","summary":[]}"""
            val call = call("query_campus_board", """{"scopes":["task"]}""")
            val pending = event("response.function_call_arguments.delta", ",\"delta\":\"partial\"")
            server.enqueue(sse(pending + completed(reasoning, unstoredReasoning, call)))
            server.enqueue(sse(completed(message("你还有一项待办。"))))

            runBlocking {
                val config = config(server)
                val response = client.chat(config, messages, tool) { error("参数不能显示为正文") }
                assertEquals("call_1", response.toolCalls?.single()?.id)
                assertEquals(
                    """{"scopes":["task"]}""",
                    response.toolCalls
                        ?.single()
                        ?.function
                        ?.arguments,
                )
                val history = messages + response + ChatMessage("tool", "[]", toolCallId = "call_1")
                val text = mutableListOf<String>()
                val answer = client.chat(config, history, tool = null) { text += it }
                assertEquals("你还有一项待办。", answer.content)
                assertEquals(listOf("你还有一项待办。"), text)
            }

            val first = parse(server.takeRequest().body!!.utf8())
            assertEquals(JsonPrimitive(false), first["parallel_tool_calls"])
            val offered =
                first
                    .getValue("tools")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("query_campus_board", offered.text("name"))
            assertEquals(JsonPrimitive(false), offered["strict"])
            assertFalse("function" in offered)
            assertEquals(
                "reasoning.encrypted_content",
                first
                    .getValue("include")
                    .jsonArray
                    .single()
                    .jsonPrimitive.content,
            )
            val next =
                parse(server.takeRequest().body!!.utf8())
                    .getValue("input")
                    .jsonArray
                    .drop(messages.size)
                    .map { it.jsonObject }
            assertEquals(3, next.size)
            assertEquals(parse(reasoning), next[0])
            assertEquals(parse(call), next[1])
            assertEquals(parse("""{"type":"function_call_output","call_id":"call_1","output":"[]"}"""), next[2])
        }

    @Test
    fun refusesTruncatedParallelUnsolicitedAndMalformedToolCalls() =
        MockWebServer().use { server ->
            server.start()
            val offered = ChatTool.EDIT_CAMPUS_BOARD
            val validCall = call("edit_campus_board", "{}")
            val cases =
                listOf(
                    event("response.output_item.done", ""","item":$validCall""") to ChatFailure.INCOMPLETE_RESPONSE,
                    event("response.incomplete") to ChatFailure.INCOMPLETE_RESPONSE,
                    completed(validCall, validCall) to ChatFailure.INVALID_RESPONSE,
                    completed(call("unknown", "{}")) to ChatFailure.INVALID_RESPONSE,
                    completed(call("edit_campus_board", "[]")) to ChatFailure.INVALID_RESPONSE,
                )
            for ((body, expected) in cases) {
                server.enqueue(sse(body))
                val error = assertThrows(ChatException::class.java) { runBlocking { client.chat(config(server), messages, offered) {} } }
                assertEquals(expected, error.reason)
            }
        }

    @Test
    fun mapsImagePartsToResponsesInputAndKeepsTranscriptionSeparate() =
        MockWebServer().use { server ->
            server.start()
            server.enqueue(sse(delta("好") + completed(message("好"))))
            val image = "data:image/jpeg;base64,YQ=="
            assertEquals(listOf("好"), runBlocking { client.streamImage(config(server), "规则", "看看", image).toList() })
            val request = parse(server.takeRequest().body!!.utf8())
            val parts =
                request
                    .getValue("input")
                    .jsonArray
                    .last()
                    .jsonObject
                    .getValue("content")
                    .jsonArray
                    .map { it.jsonObject }
            assertEquals("input_text", parts[0].text("type"))
            assertEquals("input_image", parts[1].text("type"))
            assertEquals(image, parts[1].text("image_url"))
            assertFalse("include" in request)
            assertNull(transcriptionEndpoint("https://host.example/v1/responses"))
        }

    @Test
    fun migratesSavedLegacyPathAndRetainsExplicitCompatibility() {
        val legacy = "https://example.test/gateway/v1/chat/completions"
        val responses = "https://example.test/gateway/v1/responses"
        assertEquals(responses, chatEndpoint("https://example.test/gateway/v1/")?.toString())
        assertEquals(responses, chatEndpoint(legacy, migrateLegacy = true)?.toString())
        assertEquals(legacy, chatEndpoint(legacy)?.toString())
        assertEquals("https://example.test/v1/responses", chatEndpoint("https://example.test")?.toString())
        assertEquals(chatEndpoint(legacy)?.modelApiBase(), chatEndpoint(responses)?.modelApiBase())
        assertNull(chatEndpoint("https://example.test/v1/audio/transcriptions"))
    }

    private fun config(server: MockWebServer) = ModelConfig(server.url("/v1/responses"), "demo", "sample-key")

    private fun sse(body: String): MockResponse =
        MockResponse
            .Builder()
            .setHeader("Content-Type", "text/event-stream")
            .body(body)
            .build()

    private fun event(
        type: String,
        fields: String = "",
    ): String = "event: $type\ndata: {\"type\":\"$type\"$fields}\n\n"

    private fun delta(text: String): String = event("response.output_text.delta", ",\"delta\":${JsonPrimitive(text)}")

    private fun completed(vararg items: String): String =
        event("response.completed", ""","response":{"status":"completed","output":[${items.joinToString(",")}] }""")

    private fun message(text: String): String =
        """{"type":"message","id":"msg_1","role":"assistant","status":"completed","content":[{"type":"output_text","text":${JsonPrimitive(
            text,
        )}}]}"""

    private fun call(
        name: String,
        arguments: String,
    ): String =
        """{"type":"function_call","id":"fc_1","call_id":"call_1","name":"$name","arguments":${JsonPrimitive(
            arguments,
        )},"status":"completed"}"""

    private fun parse(text: String): JsonObject = encoJson.parseToJsonElement(text).jsonObject

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content
}
