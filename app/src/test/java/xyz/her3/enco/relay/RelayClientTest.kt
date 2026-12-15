package xyz.her3.enco.relay

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.her3.enco.core.protocol.encoJson
import java.io.IOException
import java.net.InetAddress
import java.net.SocketException
import java.net.UnknownHostException

class RelayClientTest {
    @Test
    fun downloadRetriesSocketAbortButRejectsBadContent() {
        val target = RelayBinding("https://192.0.2.10:9174", "PC", RelayCredential("device", "phone", "test"))
        val file = RelayFile("test", "report.png", 2)
        var attempts = 0
        val api =
            client { request ->
                if (++attempts == 1) throw SocketException("aborted")
                response(request, "ok")
            }
        assertEquals("ok", runBlocking { api.download(target, file) }.decodeToString())
        assertEquals(2, attempts)
        assertThrows(RelayFileIntegrityException::class.java) {
            runBlocking { api.download(target, file.copy(sha256 = "0".repeat(64))) }
        }
        assertEquals(3, attempts)
    }

    @Test
    fun archiveKeepsVisibleTextAndUpdatesBySession() =
        runBlocking {
            val messages =
                listOf(
                    xyz.her3.enco.llm
                        .ChatMessage("system", "private"),
                    xyz.her3.enco.llm
                        .ChatMessage("user", "课表"),
                    xyz.her3.enco.llm
                        .ChatMessage("tool", "private"),
                    xyz.her3.enco.llm
                        .ChatMessage("assistant", "明天", reasoning = "private"),
                )
            val chat = checkNotNull(archiveChat("1", messages))
            val old = chat.copy(id = "2")
            val merged = mergeChats(listOf(old, chat.copy(messages = emptyList())), listOf(chat))
            assertEquals(listOf(chat, old), merged)
            val data =
                archivePayload(
                    merged,
                    "中文",
                    listOf(
                        xyz.her3.enco.core.api
                            .Skill(name = "查询", trigger = "课表"),
                    ),
                )
            assertFalse(data.toString().contains("private"))
            assertEquals(2, chat.messages.size)
            val target = RelayBinding("https://192.0.2.10:9174", "PC", RelayCredential("device", "phone", "test"))
            val api =
                client { request ->
                    assertEquals("/api/v1/devices/device/archive", request.url.encodedPath)
                    assertEquals("Bearer test", request.header("Authorization"))
                    val body = request.jsonBody()
                    if (body["revision"] == JsonPrimitive(1)) {
                        assertEquals(data, body.getValue("archive"))
                        response(request, """{"revision":1}""")
                    } else {
                        assertEquals(kotlinx.serialization.json.JsonNull, body.getValue("archive"))
                        response(request, """{"revision":2}""")
                    }
                }
            api.pushArchive(target, 1, data)
            api.pushArchive(target, 2, null)
        }

    @Test
    fun campusPushUsesPairedDeviceAndExplicitNullToClear() =
        runBlocking {
            val target = RelayBinding("https://192.0.2.10:9174", "PC", RelayCredential("device", "phone", "test"))
            val api =
                client { request ->
                    assertEquals("PUT", request.method)
                    assertEquals("/api/v1/devices/device/campus", request.url.encodedPath)
                    assertEquals("Bearer test", request.header("Authorization"))
                    assertEquals(kotlinx.serialization.json.JsonNull, request.jsonBody().getValue("board"))
                    response(request, """{"revision":5}""")
                }
            api.pushCampus(target, 5, null)
        }

    @Test
    fun defaultAndOldBindingsUseIpWithoutDns() =
        runBlocking {
            val endpoint = RelayEndpoint(Dns { throw UnknownHostException(it) }, "https://192.0.2.10:9174", "old.example.com")
            for (address in listOf("", "https://old.example.com:9174", "https://192.0.2.10:9174")) {
                assertEquals("https://192.0.2.10:9174/", endpoint.resolve(address).toString())
            }
            val custom = RelayEndpoint(Dns { listOf(InetAddress.getByName("203.0.113.10")) })
            assertEquals("https://203.0.113.10:8443/", custom.resolve("https://custom.example:8443").toString())
        }

    @Test
    fun validatesPairingBeforeRequestingAnything() {
        val client = RelayClient()
        val valid = client.parsePairing(qr("https://old.example.com:443"))
        assertEquals("https://old.example.com/", valid.relayUrl)
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("http://old.example.com:9174")) }
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("https://user@old.example.com:9174")) }
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("https://old.example.com:9174", version = 2)) }
    }

    @Test
    fun pairsWithoutBearerAndUsesBoundCredentialsForTransferAndResponses() =
        runBlocking {
            val captured = mutableListOf<Request>()
            val client =
                client { request ->
                    captured += request
                    val body =
                        when (request.url.encodedPath) {
                            "/api/v1/devices/pair/approve" -> """{"device_id":"pc","credential_id":"phone","phone_token":"test"}"""
                            "/api/v1/devices/pc/status" -> """{"online":true}"""
                            "/api/v1/sessions" -> """{"session_id":"s","task_id":"t","status":"pending"}"""
                            "/api/v1/tasks/t/approvals" -> """{"status":"accepted"}"""
                            else -> error("Unexpected request ${request.url}")
                        }
                    response(request, body)
                }
            val qr = client.parsePairing(qr("https://192.0.2.10:9174"))
            val binding = client.pair(qr, client.resolvePairing(qr), "测试手机")
            assertTrue(client.online(binding))
            val pending = client.create(binding, "实验报告", "对话", "full", listOf("file-1"))
            assertEquals("pending", pending.status)
            client.respond(binding, pending.taskId, 25, buildJsonObject { put("approved", true) })
            assertEquals(4, captured.size)
            assertTrue(captured.all { it.url.host == "192.0.2.10" && it.url.port == 9174 && it.url.isHttps })
            assertNull(captured.first().header("Authorization"))
            assertTrue(captured.drop(1).all { it.header("Authorization") == "Bearer test" })
            val transfer = captured[2].jsonBody()
            assertEquals(JsonPrimitive("full"), transfer["context_format"])
            assertEquals(listOf(JsonPrimitive("file-1")), transfer.getValue("file_ids").jsonArray)
            val reply = captured[3].jsonBody()
            assertEquals(JsonPrimitive(25), reply["event_id"])
            assertEquals(JsonPrimitive(true), reply.getValue("response").jsonObject["approved"])
        }

    @Test
    fun doesNotSendWhenDnsFailsAndReportsAmbiguousSubmissionWithoutRetry() =
        runBlocking {
            val binding = RelayBinding("https://custom.example:9174", "PC", RelayCredential("pc", "phone", "test"))
            var requested = false
            val failedDns =
                RelayClient(
                    RelayEndpoint(Dns { throw UnknownHostException(it) }),
                    transport { request ->
                        requested = true
                        response(request, """{"online":true}""")
                    },
                )
            try {
                failedDns.online(binding)
                error("Expected DNS failure")
            } catch (_: UnknownHostException) {
                assertFalse(requested)
            }
            var requests = 0
            val failedSubmit =
                client {
                    requests++
                    throw IOException("Disconnected")
                }
            try {
                failedSubmit.continueSession(binding, "s", "请继续", emptyList())
                error("Expected an unknown submission result")
            } catch (_: RelaySubmissionUnknownException) {
                assertEquals(1, requests)
            }
        }

    private fun qr(
        url: String,
        version: Int = 1,
    ): String = """{"type":"enco-relay-pairing","version":$version,"relay_url":"$url","device_name":"PC","code":"abc123"}"""

    private fun client(handle: (Request) -> Response): RelayClient =
        RelayClient(RelayEndpoint(Dns { listOf(InetAddress.getByName("203.0.113.20")) }), transport(handle))

    private fun transport(handle: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { handle(it.request()) }.build()

    private fun response(
        request: Request,
        body: String,
    ): Response =
        Response
            .Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody())
            .build()

    private fun Request.jsonBody() = encoJson.parseToJsonElement(Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()).jsonObject
}
