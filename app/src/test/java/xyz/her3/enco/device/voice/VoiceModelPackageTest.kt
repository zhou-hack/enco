package xyz.her3.enco.device.voice

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class VoiceModelPackageTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun validatesBothFilesBeforePublishingAndReusesInstalledModel() =
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                val directory = temp.root.resolve("model")
                val pack = pack(server)
                server.enqueue(MockResponse(body = "weights"))
                server.enqueue(MockResponse(body = "tokens"))
                val progress = mutableListOf<Pair<Int, Boolean>>()
                assertFalse(pack.isReady())
                assertEquals(0, server.requestCount)

                pack.download { percent -> progress.add(percent to pack.isReady()) }

                assertTrue(pack.isReady())
                assertEquals("weights", directory.resolve("model.int8.onnx").readText())
                assertEquals("tokens", directory.resolve("tokens.txt").readText())
                assertEquals(100 to true, progress.last())
                assertTrue(progress.dropLast(1).none { it.second })
                pack.download {}
                assertEquals(2, server.requestCount)
            }
        }

    @Test
    fun mismatchedDigestLeavesNoInstalledPackageAndCanRetry() =
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                val pack = pack(server)
                server.enqueue(MockResponse(body = "weights"))
                server.enqueue(MockResponse(body = "broken"))

                assertTrue(runCatching { pack.download {} }.exceptionOrNull() is VoiceModelIntegrityException)
                assertFalse(pack.isReady())
                assertTrue(
                    temp.root
                        .listFiles()
                        .orEmpty()
                        .isEmpty(),
                )

                server.enqueue(MockResponse(body = "weights"))
                server.enqueue(MockResponse(body = "tokens"))
                pack.download {}
                assertTrue(pack.isReady())
            }
        }

    @Test
    fun cancellationNeverPublishesAnIncompletePackage() =
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                val pack = pack(server)
                server.enqueue(MockResponse(body = "weights"))
                val job = launch(start = CoroutineStart.LAZY) { pack.download { coroutineContext[Job]?.cancel() } }
                job.start()
                job.join()
                assertTrue(job.isCancelled)
                assertFalse(pack.isReady())
            }
        }

    @Test
    fun retriesAnUnavailableSourceWithTheSameVerifiedFile() =
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(code = 503))
                server.enqueue(MockResponse(body = "weights"))
                server.enqueue(MockResponse(body = "tokens"))
                val pack = pack(server, server.url("/fallback/model").toString())
                pack.download {}
                assertTrue(pack.isReady())
                assertEquals(3, server.requestCount)
                server.takeRequest()
                assertEquals("/fallback/model", server.takeRequest().target)
            }
        }

    @Test
    fun preservesTheMono16kPcmWavUsedByCloudTranscription() {
        val samples = shortArrayOf(0, 0x1234, -321)
        val wav = VoiceRecording(samples).toWav()
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals(16_000, header.getInt(24))
        assertEquals(6, header.getInt(40))
        assertEquals(samples.toList(), (44 until wav.size step 2).map(header::getShort))
    }

    private fun pack(
        server: MockWebServer,
        modelFallback: String? = null,
    ): VoiceModelPackage {
        fun file(
            name: String,
            body: String,
            fallbackUrl: String? = null,
        ): VoiceModelFile =
            VoiceModelFile(
                name,
                server.url("/$name").toString(),
                body.length.toLong(),
                MessageDigest.getInstance("SHA-256").digest(body.encodeToByteArray()).toHexString(),
                fallbackUrl,
            )
        return VoiceModelPackage(
            temp.root.resolve("model"),
            listOf(file("model.int8.onnx", "weights", modelFallback), file("tokens.txt", "tokens")),
            OkHttpClient(),
        )
    }
}
