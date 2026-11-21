package xyz.her3.enco.device.share

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source
import xyz.her3.enco.device.ScreenCapture
import java.io.File
import java.io.IOException
import java.io.Writer
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.ZipException
import kotlin.math.roundToInt

internal data class SharedFile(
    val uri: Uri,
    val mime: String?,
)

internal data class SharedDocument(
    val title: String,
    val body: String = "",
    val pageImages: List<String> = emptyList(),
    val partial: Boolean = false,
)

internal enum class SharedFileFailure {
    ACCESS,
    UNSUPPORTED,
    LOCKED,
    LIMIT,
    READ,
}

internal class SharedFileException(
    val reason: SharedFileFailure,
) : IOException(reason.name)

internal class SharedDocumentReader(
    private val context: Context,
) {
    suspend fun read(source: SharedFile): SharedDocument =
        withContext(Dispatchers.IO) {
            val uri = source.uri
            if (uri.scheme != ContentResolver.SCHEME_CONTENT ||
                context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw SharedFileException(SharedFileFailure.ACCESS)
            }
            val resolver = context.contentResolver
            val title =
                resolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0)?.take(200).orEmpty() else ""
                    }.orEmpty()
            val path = File.createTempFile("enco-share-", ".tmp", context.cacheDir)
            try {
                copySharedFile(resolver, uri, path)
                val header =
                    path.inputStream().source().buffer().use { input ->
                        input.request(1024)
                        input.readByteArray(minOf(1024L, input.buffer.size))
                    }
                when {
                    header.toString(Charsets.ISO_8859_1).contains("%PDF-") -> {
                        readPdf(path, title)
                    }

                    header.size >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() -> {
                        val parsed = readSharedOfficeFile(path) ?: throw SharedFileException(SharedFileFailure.UNSUPPORTED)
                        SharedDocument(title, parsed.body, partial = parsed.partial)
                    }

                    source.mime == "text/plain" || title.endsWith(".txt", ignoreCase = true) -> {
                        readPlainText(path, title)
                    }

                    else -> {
                        throw SharedFileException(SharedFileFailure.UNSUPPORTED)
                    }
                }
            } catch (error: SharedFileException) {
                throw error
            } catch (_: InvalidPasswordException) {
                throw SharedFileException(SharedFileFailure.LOCKED)
            } catch (_: SecurityException) {
                throw SharedFileException(SharedFileFailure.ACCESS)
            } catch (_: ZipException) {
                throw SharedFileException(SharedFileFailure.READ)
            } finally {
                path.delete()
            }
        }

    private suspend fun copySharedFile(
        resolver: ContentResolver,
        uri: Uri,
        file: File,
    ) {
        val stream = resolver.openInputStream(uri) ?: throw SharedFileException(SharedFileFailure.ACCESS)
        stream.use { input ->
            file.outputStream().use { output ->
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(chunk)
                    if (count < 0) break
                    total += count
                    if (total > FILE_BYTES_LIMIT) throw SharedFileException(SharedFileFailure.LIMIT)
                    output.write(chunk, 0, count)
                }
            }
        }
    }

    private suspend fun readPdf(
        file: File,
        title: String,
    ): SharedDocument {
        PDFBoxResourceLoader.init(context.applicationContext)
        val scratch = MemoryUsageSetting.setupMixed(8 * 1024 * 1024L, 64 * 1024 * 1024L).setTempDir(context.cacheDir)
        val extracted =
            PDDocument.load(file, scratch).use { pdf ->
                val stripper =
                    PDFTextStripper().apply {
                        setSortByPosition(true)
                        setEndPage(PDF_TEXT_PAGES)
                    }
                val result = DocumentText()
                val coroutine = currentCoroutineContext()
                val writer =
                    object : Writer() {
                        override fun write(
                            chars: CharArray,
                            off: Int,
                            len: Int,
                        ) {
                            coroutine.ensureActive()
                            result.append(String(chars, off, len), body = true)
                            if (result.full) throw TextLimitReached()
                        }

                        override fun flush() = Unit

                        override fun close() = Unit
                    }
                var partial = pdf.numberOfPages > PDF_TEXT_PAGES
                try {
                    stripper.writeText(pdf, writer)
                } catch (_: TextLimitReached) {
                    partial = true
                }
                result.result(partial)
            }
        if (extracted.body.isNotBlank()) return SharedDocument(title, extracted.body, partial = extracted.partial)
        return readScannedPdf(file, title)
    }

    private suspend fun readScannedPdf(
        file: File,
        title: String,
    ): SharedDocument {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer =
            try {
                PdfRenderer(descriptor)
            } catch (error: Exception) {
                descriptor.close()
                throw error
            }
        return renderer.use { pdf ->
            val pages =
                buildList {
                    for (index in 0 until minOf(pdf.pageCount, PDF_IMAGE_PAGES)) {
                        currentCoroutineContext().ensureActive()
                        pdf.openPage(index).use { page ->
                            val scale = 1280f / maxOf(page.width, page.height).coerceAtLeast(1)
                            val width = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val height = (page.height * scale).roundToInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                add(ScreenCapture.imageDataUrl(bitmap))
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            SharedDocument(title, pageImages = pages, partial = pdf.pageCount > pages.size)
        }
    }

    private fun readPlainText(
        file: File,
        title: String,
    ): SharedDocument {
        val limit = 128 * 1024L
        val bytes =
            file.inputStream().source().buffer().use { source ->
                source.request(limit)
                source.readByteArray(minOf(source.buffer.size, limit))
            }
        val text =
            if (bytes.size >= 2 && (bytes[0] == 0xff.toByte() || bytes[0] == 0xfe.toByte())) {
                bytes.toString(Charsets.UTF_16)
            } else {
                try {
                    Charsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString()
                        .trimStart('\uFEFF')
                } catch (_: CharacterCodingException) {
                    bytes.toString(Charset.forName("GB18030"))
                }
            }
        if ('\u0000' in text) throw SharedFileException(SharedFileFailure.READ)
        val output = DocumentText().apply { append(text, body = true) }.result(file.length() > limit)
        return SharedDocument(title, output.body, partial = output.partial)
    }

    private class TextLimitReached : IOException()

    private companion object {
        const val FILE_BYTES_LIMIT = 24 * 1024 * 1024
        const val PDF_TEXT_PAGES = 50
        const val PDF_IMAGE_PAGES = 3
    }
}
