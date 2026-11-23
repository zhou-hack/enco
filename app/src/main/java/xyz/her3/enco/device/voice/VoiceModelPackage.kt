package xyz.her3.enco.device.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class VoiceModelFile(
    val name: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val fallbackUrl: String? = null,
)

internal class VoiceModelSpaceException : IOException()

internal class VoiceModelIntegrityException : IOException()

internal object SenseVoiceModel {
    const val MODEL = "model.int8.onnx"
    const val TOKENS = "tokens.txt"
    private const val REVISION = "2365baeacb507f821a0c8120fcee3d484dba7a07"
    private const val UPSTREAM =
        "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/$REVISION"
    private const val MIRROR =
        "https://modelscope.cn/models/WEAAEW/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve"
    private val files =
        listOf(
            VoiceModelFile(
                MODEL,
                "$MIRROR/860e3f03644fb4d979bfd93c4ef345c93c0feaf8/$MODEL",
                239_233_841L,
                "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
                "$UPSTREAM/$MODEL?download=true",
            ),
            VoiceModelFile(
                TOKENS,
                "$MIRROR/6652fb804909a130d070d533690dd578e983784d/$TOKENS",
                315_894L,
                "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
                "$UPSTREAM/$TOKENS?download=true",
            ),
        )
    private val client by lazy {
        OkHttpClient
            .Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followSslRedirects(false)
            .build()
    }

    fun installedDirectory(context: Context): File? =
        directory(context).takeIf { folder -> files.all { folder.resolve(it.name).hasLength(it.bytes) } }

    fun downloadPackage(context: Context): VoiceModelPackage = VoiceModelPackage(directory(context), files, client)

    private fun directory(context: Context): File = context.noBackupFilesDir.resolve("voice/sensevoice-small-int8-$REVISION")
}

internal class VoiceModelPackage(
    private val directory: File,
    private val files: List<VoiceModelFile>,
    private val calls: Call.Factory,
) {
    internal fun isReady(): Boolean = files.all { directory.resolve(it.name).hasLength(it.bytes) }

    suspend fun download(onPercent: (Int) -> Unit): Unit =
        withContext(Dispatchers.IO) {
            installMutex.withLock {
                if (isReady()) return@withLock
                val parent = checkNotNull(directory.parentFile)
                if (!parent.mkdirs() && !parent.isDirectory) throw IOException("无法创建语音模型目录")

                // 目录提交前不对识别器可见。再次下载时回收进程中断遗留的临时包。
                val prefix = ".${directory.name}.download-"
                parent.listFiles { name -> name.name.startsWith(prefix) }?.forEach { stale ->
                    if (!stale.deleteRecursively()) throw IOException("无法清理语音模型临时目录")
                }
                val total = files.sumOf(VoiceModelFile::bytes)
                if (parent.usableSpace < total) throw VoiceModelSpaceException()
                val staging = Files.createTempDirectory(parent.toPath(), prefix).toFile()
                try {
                    var completed = 0L
                    var previousPercent = -1
                    for (file in files) {
                        fetch(file, staging.resolve(file.name)) { bytes ->
                            val percent = ((completed + bytes) * 100 / total).toInt().coerceAtMost(99)
                            if (percent != previousPercent) {
                                previousPercent = percent
                                onPercent(percent)
                            }
                        }
                        completed += file.bytes
                    }
                    ensureActive()
                    if (!directory.deleteRecursively()) throw IOException("无法替换受损的语音模型")
                    Files.move(staging.toPath(), directory.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    onPercent(100)
                } finally {
                    staging.deleteRecursively()
                }
            }
        }

    private suspend fun fetch(
        file: VoiceModelFile,
        destination: File,
        onBytes: (Long) -> Unit,
    ) {
        try {
            fetchFrom(file.url, file, destination, onBytes)
        } catch (error: IOException) {
            val fallbackUrl = file.fallbackUrl ?: throw error
            currentCoroutineContext().ensureActive()
            onBytes(0)
            fetchFrom(fallbackUrl, file, destination, onBytes)
        }
    }

    private suspend fun fetchFrom(
        url: String,
        file: VoiceModelFile,
        destination: File,
        onBytes: (Long) -> Unit,
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        val call =
            calls.newCall(
                Request
                    .Builder()
                    .url(url)
                    .header("Accept-Encoding", "identity")
                    .build(),
            )
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    try {
                        response.use {
                            if (!it.isSuccessful) throw IOException("下载语音模型失败：HTTP ${it.code}")
                            if (!continuation.isActive) return
                            writeModelFile(file, destination, it, onBytes)
                        }
                        continuation.resume(Unit)
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            },
        )
    }

    private fun writeModelFile(
        file: VoiceModelFile,
        destination: File,
        response: Response,
        onBytes: (Long) -> Unit,
    ) {
        val body = response.body
        val length = body.contentLength()
        if (length >= 0L && length != file.bytes) throw VoiceModelIntegrityException()
        val checksum = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        body.byteStream().use { input ->
            destination.outputStream().buffered().use { output ->
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    written += size
                    if (written > file.bytes) throw VoiceModelIntegrityException()
                    output.write(buffer, 0, size)
                    checksum.update(buffer, 0, size)
                    onBytes(written)
                }
            }
        }
        if (written != file.bytes || checksum.digest().toHexString() != file.sha256) throw VoiceModelIntegrityException()
    }

    private companion object {
        val installMutex = Mutex()
    }
}

private fun File.hasLength(expected: Long): Boolean = isFile && length() == expected
