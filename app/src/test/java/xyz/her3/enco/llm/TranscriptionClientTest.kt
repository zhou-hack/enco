package xyz.her3.enco.llm

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptionClientTest {
    @Test
    fun sendsWavAndModelAndReadsTranscript() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(body = """{"text":"  校园语音测试。  ","duration":2}"""))
            val config = TranscriptionConfig(server.url("/v1/audio/transcriptions"), "test-asr", "test-key")
            val transcript = runBlocking { TranscriptionClient().transcribe(config, "RIFF-example-wave".encodeToByteArray()) }
            assertEquals("校园语音测试。", transcript)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/audio/transcriptions", request.url.encodedPath)
            assertEquals("Bearer test-key", request.headers["Authorization"])
            assertTrue(request.headers["Content-Type"]!!.startsWith("multipart/form-data;"))
            val body = request.body!!.utf8()
            assertTrue(body.contains("name=\"model\""))
            assertTrue(body.contains("test-asr"))
            assertTrue(body.contains("name=\"file\"; filename=\"voice.wav\""))
            assertTrue(body.contains("Content-Type: audio/wav"))
            assertTrue(body.contains("RIFF-example-wave"))
        }
    }

    @Test
    fun handlesUnauthorizedAndMalformedResponsesWithoutExposingServerContent() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse(code = 401, body = "private error"))
            server.enqueue(MockResponse(body = """{"message":"not a transcript"}"""))
            val config = TranscriptionConfig(server.url("/v1/audio/transcriptions"), "test-asr", "")
            val client = TranscriptionClient()
            for (reason in listOf(TranscriptionFailure.AUTHORIZATION, TranscriptionFailure.INVALID_RESPONSE)) {
                val failure =
                    assertThrows(TranscriptionException::class.java) {
                        runBlocking { client.transcribe(config, byteArrayOf(0)) }
                    }
                assertEquals(reason, failure.reason)
                assertEquals(reason.name, failure.message)
                assertNull(server.takeRequest().headers["Authorization"])
            }
        }
    }
}
