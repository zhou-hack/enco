package xyz.her3.enco.llm

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import xyz.her3.enco.core.protocol.encoJson
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal enum class TranscriptionFailure {
    AUTHORIZATION,
    INVALID_RESPONSE,
    NETWORK,
    SERVICE,
}

internal class TranscriptionException(
    val reason: TranscriptionFailure,
) : IOException(reason.name)

internal class TranscriptionClient {
    private val client =
        OkHttpClient
            .Builder()
            .callTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

    suspend fun transcribe(
        config: TranscriptionConfig,
        wav: ByteArray,
    ): String {
        val body =
            MultipartBody
                .Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", config.model)
                .addFormDataPart("file", "voice.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .build()
        val request =
            Request
                .Builder()
                .url(config.endpoint)
                .post(body)
                .apply { if (config.apiKey.isNotEmpty()) header("Authorization", "Bearer ${config.apiKey}") }
                .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        continuation.resumeWithException(TranscriptionException(TranscriptionFailure.NETWORK))
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val transcript =
                            try {
                                response.use { readTranscript(it) }
                            } catch (error: TranscriptionException) {
                                continuation.resumeWithException(error)
                                return
                            } catch (_: IOException) {
                                continuation.resumeWithException(TranscriptionException(TranscriptionFailure.NETWORK))
                                return
                            } catch (_: SerializationException) {
                                continuation.resumeWithException(TranscriptionException(TranscriptionFailure.INVALID_RESPONSE))
                                return
                            }
                        continuation.resume(transcript)
                    }
                },
            )
        }
    }

    private fun readTranscript(response: Response): String {
        if (response.code == 401 || response.code == 403) throw TranscriptionException(TranscriptionFailure.AUTHORIZATION)
        if (!response.isSuccessful) throw TranscriptionException(TranscriptionFailure.SERVICE)
        val source = response.body.source()
        if (source.request(64 * 1024L + 1)) throw TranscriptionException(TranscriptionFailure.INVALID_RESPONSE)
        return encoJson.decodeFromString<Transcript>(source.readUtf8()).text.trim()
    }

    @Serializable
    private data class Transcript(
        val text: String,
    )
}
