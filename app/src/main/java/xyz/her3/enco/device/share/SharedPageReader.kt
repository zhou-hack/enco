package xyz.her3.enco.device.share

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.htmlcleaner.CleanerProperties
import org.htmlcleaner.ContentNode
import org.htmlcleaner.HtmlCleaner
import org.htmlcleaner.TagNode
import org.htmlcleaner.Utils
import xyz.her3.enco.core.agent.SharedContentSummarizer
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal data class SharedInput(
    val title: String,
    val text: String,
    val html: String,
)

internal data class SharedArticle(
    val title: String,
    val body: String,
)

internal class SharedPageReader {
    private val client =
        OkHttpClient
            .Builder()
            .dns { host ->
                Dns.SYSTEM
                    .lookup(host)
                    .filter(::isPublicShareAddress)
                    .ifEmpty { throw UnknownHostException() }
            }.proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()

    suspend fun read(input: SharedInput): SharedArticle? =
        withContext(Dispatchers.IO) {
            val inline = input.html.takeIf(String::isNotBlank)?.let(::extractSharedArticle)
            val text = inline?.body ?: input.text
            val title = input.title.ifBlank { inline?.title.orEmpty() }
            val match = link.find(text) ?: link.find(input.text)
            if (match == null) return@withContext text.trim().takeIf(String::isNotEmpty)?.let { SharedArticle(title, it) }
            val url = match.value.trimEnd('.', ',', ';', ')', ']', '}').toHttpUrlOrNull()
            val receivedText = link.replace(text, "").trim()
            val hasSharedBody = receivedText.length >= 160 && receivedText != title.trim()
            if (hasSharedBody) return@withContext SharedArticle(title, receivedText)

            if (url == null) return@withContext null
            val httpsUrl = if (url.isHttps) url else url.newBuilder().scheme("https").build()
            val publicPage =
                try {
                    withTimeoutOrNull(12_000L) { readPage(httpsUrl) }
                } catch (_: IOException) {
                    null
                }
            publicPage?.let { it.copy(title = it.title.ifBlank { title }) }
        }

    private suspend fun readPage(initial: HttpUrl): SharedArticle? {
        var url = initial
        repeat(4) {
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            when (val page = fetch(url)) {
                is Page.Redirect -> url = page.url
                is Page.Content -> return page.article
                null -> return null
            }
        }
        return null
    }

    private suspend fun fetch(url: HttpUrl): Page? =
        suspendCancellableCoroutine { continuation ->
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Accept", "text/html, application/xhtml+xml, text/plain")
                    .build()
            val call = client.newCall(request)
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
                        continuation.resumeWith(runCatching { response.use(::readResponse) })
                    }
                },
            )
        }

    private fun readResponse(response: Response): Page? {
        if (response.isRedirect) {
            return response.header("Location")?.let(response.request.url::resolve)?.let { Page.Redirect(it) }
        }
        if (!response.isSuccessful) return null
        val media = response.body.contentType() ?: return null
        val type = "${media.type}/${media.subtype}"
        if (type !in setOf("text/html", "application/xhtml+xml", "text/plain")) return null
        val source = response.body.source()
        source.request(MAX_PAGE_BYTES)
        val bytes = source.readByteArray(minOf(source.buffer.size, MAX_PAGE_BYTES))
        val charset = media.charset() ?: declaredCharset(bytes) ?: Charsets.UTF_8
        val text = bytes.toString(charset).trimStart('\uFEFF')
        val article =
            if (type == "text/plain") {
                SharedArticle("", text.trim().take(SharedContentSummarizer.BODY_LIMIT))
            } else {
                extractSharedArticle(text)
            }
        return article.takeIf { it.body.isNotBlank() }?.let { Page.Content(it) }
    }

    private sealed interface Page {
        data class Redirect(
            val url: HttpUrl,
        ) : Page

        data class Content(
            val article: SharedArticle,
        ) : Page
    }

    private companion object {
        const val MAX_PAGE_BYTES = 1024 * 1024L
        val link = Regex("""https?://[^\s<>"“”‘’　，。！？、]+""", RegexOption.IGNORE_CASE)
        val charset = Regex("""<meta\s+[^>]*?charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)

        fun declaredCharset(bytes: ByteArray): Charset? {
            val head = String(bytes, 0, minOf(bytes.size, 8192), Charsets.ISO_8859_1)
            val name = charset.find(head)?.groupValues?.get(1) ?: return null
            return try {
                Charset.forName(name)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

internal fun extractSharedArticle(html: String): SharedArticle {
    val properties =
        CleanerProperties().apply {
            pruneTags = "script,style,noscript,template,svg,iframe,nav,footer,aside,form"
            isOmitComments = true
        }
    val document = HtmlCleaner(properties).clean(html)
    val title =
        document
            .findElementByAttValue("property", "og:title", true, false)
            ?.getAttributeByName("content")
            .orEmpty()
            .ifBlank {
                document
                    .findElementByName("title", true)
                    ?.text
                    ?.toString()
                    .orEmpty()
            }
    val body = document.findElementByName("body", true) ?: document
    val main =
        body.findElementByName("article", true) ?: body.findElementByName("main", true)
            ?: body.findElementByAttValue("role", "main", true, false)
    val article = main?.let(::sharedText).orEmpty()
    return SharedArticle(Utils.deserializeEntities(title, true).trim().take(200), article.ifBlank { sharedText(body) })
}

private fun sharedText(root: TagNode): String {
    val text = StringBuilder()
    val nodes = ArrayDeque<Any>()
    nodes.addLast(root)
    while (nodes.isNotEmpty() && text.length < SharedContentSummarizer.BODY_LIMIT) {
        when (val node = nodes.removeLast()) {
            is ContentNode -> {
                text.append(node.content)
            }

            is TagNode -> {
                if (!node.hasAttribute("hidden") && node.getAttributeByName("aria-hidden") != "true") {
                    if (node.name in textBlocks) text.append(' ')
                    for (child in node.allChildren.asReversed()) nodes.addLast(child)
                }
            }
        }
    }
    return Utils
        .deserializeEntities(text.toString(), true)
        .replace(whitespace, " ")
        .trim()
        .take(SharedContentSummarizer.BODY_LIMIT)
}

private val textBlocks = setOf("br", "div", "p", "li", "tr", "section", "h1", "h2", "h3", "h4", "blockquote")
private val whitespace = Regex("[\\s\\p{Z}]+")

internal fun isPublicShareAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) {
        return false
    }
    val bytes = address.address
    val first = bytes[0].toInt() and 255
    val second = bytes[1].toInt() and 255
    return if (bytes.size == 4) {
        first in 1..223 && !(first == 100 && second in 64..127) &&
            !(first == 192 && second == 0) && !(first == 198 && second in 18..19)
    } else {
        first and 0xe0 == 0x20 && !(first == 0x20 && second == 0x02) &&
            !(first == 0x20 && second == 0x01 && bytes[2] == 0.toByte() && bytes[3] == 0.toByte())
    }
}
