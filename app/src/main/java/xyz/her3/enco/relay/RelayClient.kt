package xyz.her3.enco.relay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import xyz.her3.enco.BuildConfig
import xyz.her3.enco.core.protocol.encoJson
import java.io.IOException
import java.net.Proxy
import java.net.SocketException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal const val RELAY_FILE_LIMIT = 16 * 1024 * 1024
private val jsonType = "application/json".toMediaType()

internal class RelayHttpException(
    val status: Int,
    val detail: String?,
) : IOException("Relay HTTP $status")

internal class RelayOfflineException : IOException()

internal class RelayFileTooLargeException : IOException()

internal class RelayFileIntegrityException : IOException()

internal class RelaySubmissionUnknownException(
    cause: Exception,
) : IOException(cause)

internal class RelayEndpoint(
    private val dns: Dns = Dns.SYSTEM,
    private val defaultAddress: String = BuildConfig.RELAY_DEFAULT_ADDRESS,
    private val legacyHost: String = BuildConfig.RELAY_LEGACY_HOST,
) {
    fun advertised(address: String): HttpUrl {
        val url = checked(address.ifBlank { defaultAddress })
        return if (legacyHost.isNotBlank() && url.host == legacyHost && defaultAddress.isNotBlank()) {
            checked(defaultAddress)
        } else {
            url
        }
    }

    private fun checked(address: String): HttpUrl {
        val url = requireNotNull(address.toHttpUrlOrNull())
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty())
        require(url.encodedPath == "/" && url.query == null && url.fragment == null)
        return url
    }

    suspend fun resolve(address: String): HttpUrl =
        withContext(Dispatchers.IO) {
            val url = advertised(address)
            // HTTPS 的 URL 和证书校验使用解析后的 IP，域名只参与 DNS 查询。
            if (url.host.contains(':') || ipv4.matches(url.host)) return@withContext url
            val addresses = dns.lookup(url.host)
            val ip =
                (addresses.firstOrNull { it is java.net.Inet4Address } ?: addresses.firstOrNull())
                    ?.hostAddress ?: throw UnknownHostException(url.host)
            url.newBuilder().host(ip).build()
        }

    private companion object {
        val ipv4 = Regex("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")
    }
}

internal class RelayClient(
    private val endpoint: RelayEndpoint = RelayEndpoint(),
    transport: OkHttpClient = OkHttpClient(),
) {
    private val http =
        transport
            .newBuilder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()

    fun parsePairing(raw: String): RelayPairing {
        require(raw.length <= 4096)
        val qr = encoJson.decodeFromString<RelayPairing>(raw)
        require(qr.type == "enco-relay-pairing" && qr.version == 1)
        require(qr.deviceName.isNotBlank() && qr.deviceName.length <= 120 && qr.code.matches(Regex("[a-zA-Z0-9_-]{6,12}")))
        return qr.copy(relayUrl = endpoint.advertised(qr.relayUrl).toString())
    }

    suspend fun resolvePairing(qr: RelayPairing): HttpUrl = endpoint.resolve(qr.relayUrl)

    suspend fun pair(
        qr: RelayPairing,
        shownAddress: HttpUrl,
        phoneName: String,
    ): RelayBinding {
        val credential =
            parse<RelayCredential>(
                request(shownAddress, "devices", "pair", "approve") {
                    post(
                        jsonBody(
                            buildJsonObject {
                                put("code", qr.code)
                                put("phone_name", phoneName.take(120))
                            },
                        ),
                    )
                },
            )
        return RelayBinding(qr.relayUrl, qr.deviceName, credential)
    }

    suspend fun unlink(
        binding: RelayBinding,
        wholeDevice: Boolean,
    ) {
        val suffix = if (wholeDevice) arrayOf("authorization") else arrayOf("credentials", binding.credential.credentialId)
        readJson(authorized(binding, "devices", binding.credential.deviceId, *suffix, configure = { delete() }))
    }

    suspend fun pushCampus(
        binding: RelayBinding,
        revision: Long,
        board: JsonObject?,
    ) {
        val body =
            buildJsonObject {
                put("revision", revision)
                put("board", board ?: kotlinx.serialization.json.JsonNull)
            }
        val response = readJson(authorized(binding, "devices", binding.credential.deviceId, "campus") { put(jsonBody(body)) })
        check(response["revision"] == JsonPrimitive(revision))
    }

    suspend fun pushArchive(
        binding: RelayBinding,
        revision: Long,
        archive: JsonObject?,
    ) {
        val body =
            buildJsonObject {
                put("revision", revision)
                put("archive", archive ?: kotlinx.serialization.json.JsonNull)
            }
        val response = readJson(authorized(binding, "devices", binding.credential.deviceId, "archive") { put(jsonBody(body)) })
        check(response["revision"] == JsonPrimitive(revision))
    }

    suspend fun online(binding: RelayBinding): Boolean =
        parse<RelayStatus>(authorized(binding, "devices", binding.credential.deviceId, "status")).online

    suspend fun sessions(binding: RelayBinding): List<RelaySession> =
        list(authorized(binding, "devices", binding.credential.deviceId, "sessions"), "sessions")

    suspend fun session(
        binding: RelayBinding,
        id: String,
    ): RelaySession = parse(authorized(binding, "sessions", id))

    suspend fun create(
        binding: RelayBinding,
        title: String,
        context: String,
        format: String,
        files: List<String>,
    ): RelaySubmission =
        submit(
            binding,
            arrayOf("sessions"),
            buildJsonObject {
                put("title", title.take(240))
                put("summary", context)
                put("context_format", format)
                put("file_ids", JsonArray(files.map(::JsonPrimitive)))
            },
        )

    suspend fun continueSession(
        binding: RelayBinding,
        id: String,
        prompt: String,
        files: List<String>,
    ): RelaySubmission =
        submit(
            binding,
            arrayOf("sessions", id, "tasks"),
            buildJsonObject {
                put("prompt", prompt)
                put("file_ids", JsonArray(files.map(::JsonPrimitive)))
            },
        )

    private suspend fun submit(
        binding: RelayBinding,
        path: Array<String>,
        body: JsonObject,
    ): RelaySubmission {
        val payload = jsonBody(body)
        val request =
            authorized(binding, *path, configure = {
                post(
                    object : RequestBody() {
                        override fun contentType() = payload.contentType()

                        override fun contentLength() = payload.contentLength()

                        override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)

                        override fun isOneShot() = true
                    },
                )
            })
        return try {
            parse(request)
        } catch (error: RelayHttpException) {
            if (error.status in 400..499 && error.status != 408) throw error
            throw RelaySubmissionUnknownException(error)
        } catch (error: IOException) {
            throw RelaySubmissionUnknownException(error)
        } catch (error: IllegalArgumentException) {
            throw RelaySubmissionUnknownException(error)
        } catch (error: NoSuchElementException) {
            throw RelaySubmissionUnknownException(error)
        }
    }

    suspend fun messages(
        binding: RelayBinding,
        id: String,
        before: Long? = null,
        after: Long? = null,
    ): List<RelayMessage> {
        val request =
            authorized(binding, "sessions", id, "messages", query = {
                before?.let { addQueryParameter("before_id", it.toString()) }
                after?.let { addQueryParameter("after_id", it.toString()) }
                addQueryParameter(
                    "limit",
                    (
                        if (after != null) {
                            50
                        } else if (before != null) {
                            30
                        } else {
                            20
                        }
                    ).toString(),
                )
            })
        return list(request, "messages")
    }

    suspend fun tasks(
        binding: RelayBinding,
        id: String,
    ): List<RelayTask> = list(authorized(binding, "sessions", id, "tasks"), "tasks")

    suspend fun events(
        binding: RelayBinding,
        taskId: String,
        after: Long,
    ): List<RelayEvent> =
        list(authorized(binding, "tasks", taskId, "events", query = { addQueryParameter("after_id", after.toString()) }), "events")

    suspend fun respond(
        binding: RelayBinding,
        taskId: String,
        eventId: Long,
        response: JsonObject,
    ) {
        readJson(
            authorized(binding, "tasks", taskId, "approvals", configure = {
                post(
                    jsonBody(
                        buildJsonObject {
                            put("event_id", eventId)
                            put("response", response)
                        },
                    ),
                )
            }),
        )
    }

    suspend fun upload(
        binding: RelayBinding,
        name: String,
        contentType: String,
        bytes: ByteArray,
    ): RelayFile {
        if (bytes.size > RELAY_FILE_LIMIT) throw RelayFileTooLargeException()
        return parse(
            authorized(binding, "files", configure = {
                post(
                    MultipartBody
                        .Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("file", name, bytes.toRequestBody(contentType.toMediaType()))
                        .build(),
                )
            }),
        )
    }

    suspend fun download(
        binding: RelayBinding,
        file: RelayFile,
    ): ByteArray {
        val request = authorized(binding, "files", file.id)
        return try {
            downloadOnce(request, file)
        } catch (_: SocketException) {
            // 仅对幂等的附件读取重试一次，HTTP 和完整性错误直接交给界面。
            delay(400)
            downloadOnce(request, file)
        }
    }

    private suspend fun downloadOnce(
        request: Request,
        file: RelayFile,
    ): ByteArray =
        execute(request) {
            val bytes = body.byteStream().readRelayFile()
            val hashes = listOfNotNull(header("X-Content-SHA256"), file.sha256)
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (bytes.size.toLong() != file.size || hashes.any { !it.equals(actual, ignoreCase = true) }) {
                throw RelayFileIntegrityException()
            }
            bytes
        }

    private suspend fun authorized(
        binding: RelayBinding,
        vararg segments: String,
        query: HttpUrl.Builder.() -> Unit = {},
        configure: Request.Builder.() -> Unit = {},
    ): Request =
        request(endpoint.resolve(binding.address), *segments, query = query) {
            header("Authorization", "Bearer ${binding.credential.token}")
            configure()
        }

    private fun request(
        address: HttpUrl,
        vararg segments: String,
        query: HttpUrl.Builder.() -> Unit = {},
        configure: Request.Builder.() -> Unit = {},
    ): Request {
        val url = address.newBuilder().addPathSegments("api/v1")
        segments.forEach(url::addPathSegment)
        return Request
            .Builder()
            .url(url.apply(query).build())
            .apply(configure)
            .build()
    }

    private suspend inline fun <reified T> parse(request: Request): T = encoJson.decodeFromJsonElement(readJson(request))

    private suspend inline fun <reified T> list(
        request: Request,
        key: String,
    ): List<T> = encoJson.decodeFromJsonElement(readJson(request).getValue(key))

    private suspend fun readJson(request: Request): JsonObject = execute(request) { encoJson.decodeFromString(body.string()) }

    private suspend fun <T> execute(
        request: Request,
        read: Response.() -> T,
    ): T =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val result =
                            runCatching {
                                response.use {
                                    if (!it.isSuccessful) {
                                        val detail =
                                            runCatching {
                                                encoJson.decodeFromString<JsonObject>(it.body.string())["detail"]
                                            }.getOrNull()
                                        throw RelayHttpException(it.code, (detail as? JsonPrimitive)?.contentOrNull)
                                    }
                                    it.read()
                                }
                            }
                        continuation.resumeWith(result)
                    }
                },
            )
        }

    private fun jsonBody(value: JsonObject): RequestBody = value.toString().toRequestBody(jsonType)
}
