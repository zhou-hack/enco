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
import java.net.UnknownHostException

class RelayClientTest {
    @Test
    fun resolvesDefaultAndLegacyPairingAddressesBeforeUsingHttpsOnPort9174() =
        runBlocking {
            val lookedUp = mutableListOf<String>()
            val addresses = ArrayDeque(listOf("203.0.113.10", "203.0.113.11"))
            val endpoint =
                RelayEndpoint(
                    Dns { host ->
                        lookedUp += host
                        listOf(InetAddress.getByName(addresses.removeFirst()))
                    },
                )
            val default = endpoint.resolve("")
            val legacy = endpoint.resolve("https://47.117.104.125:9174")
            assertEquals("https://203.0.113.10:9174/", default.toString())
            assertEquals("https://203.0.113.11:9174/", legacy.toString())
            assertEquals(listOf("my.her3.xyz", "my.her3.xyz"), lookedUp)
        }

    @Test
    fun validatesPairingBeforeRequestingAnything() {
        val client = RelayClient()
        val valid = client.parsePairing(qr("https://my.her3.xyz:443"))
        assertEquals("https://my.her3.xyz:9174/", valid.relayUrl)
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("http://my.her3.xyz:9174")) }
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("https://user@my.her3.xyz:9174")) }
        assertThrows(IllegalArgumentException::class.java) { client.parsePairing(qr("https://my.her3.xyz:9174", version = 2)) }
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
            val qr = client.parsePairing(qr(""))
            val binding = client.pair(qr, client.resolvePairing(qr), "测试手机")
            assertTrue(client.online(binding))
            val pending = client.create(binding, "实验报告", "对话", "full", listOf("file-1"))
            assertEquals("pending", pending.status)
            client.respond(binding, pending.taskId, 25, buildJsonObject { put("approved", true) })
            assertEquals(4, captured.size)
            assertTrue(captured.all { it.url.host == "203.0.113.20" && it.url.port == 9174 && it.url.isHttps })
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
            val binding = RelayBinding(DEFAULT_RELAY_ADDRESS, "PC", RelayCredential("pc", "phone", "test"))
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
