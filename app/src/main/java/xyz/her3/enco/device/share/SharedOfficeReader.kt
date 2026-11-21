package xyz.her3.enco.device.share

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.buffer
import okio.source
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import xyz.her3.enco.core.agent.SharedContentSummarizer
import java.io.File
import java.io.StringReader
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

internal data class SharedFileText(
    val body: String,
    val partial: Boolean = false,
)

internal suspend fun readSharedOfficeFile(file: File): SharedFileText? =
    ZipFile(file).use { document ->
        val word = document.getEntry("word/document.xml")
        val output = DocumentText()
        if (word != null) {
            document.readXml(word, OfficeTextHandler(output))
            return@use output.result()
        }

        val slides = document.parts(slidePart)
        val sheets = document.parts(sheetPart)
        if (slides.isEmpty() && sheets.isEmpty()) return@use null
        val parts = slides.ifEmpty { sheets }
        val strings = if (slides.isEmpty()) document.sharedStrings() else emptyList()
        for ((index, part) in parts.take(PART_LIMIT).withIndex()) {
            currentCoroutineContext().ensureActive()
            if (output.full) break
            output.append(if (slides.isEmpty()) "\n工作表 ${index + 1}\n" else "\n幻灯片 ${index + 1}\n")
            val handler = if (slides.isEmpty()) SpreadsheetHandler(output, strings) else OfficeTextHandler(output)
            document.readXml(part, handler)
        }
        output.result(parts.size > PART_LIMIT)
    }

private fun ZipFile.parts(pattern: Regex): List<ZipEntry> =
    entries()
        .asSequence()
        .mapNotNull { entry ->
            pattern
                .matchEntire(entry.name)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.let { index -> index to entry }
        }.sortedBy { it.first }
        .map { it.second }
        .toList()

private fun ZipFile.sharedStrings(): List<String> {
    val entry = getEntry("xl/sharedStrings.xml") ?: return emptyList()
    val handler = SharedStringsHandler()
    readXml(entry, handler)
    return handler.values
}

private fun ZipFile.readXml(
    entry: ZipEntry,
    handler: DefaultHandler,
) {
    if (entry.size > PART_BYTES_LIMIT) throw SharedFileException(SharedFileFailure.LIMIT)
    val bytes =
        getInputStream(entry).source().buffer().use { source ->
            if (source.request(PART_BYTES_LIMIT + 1)) throw SharedFileException(SharedFileFailure.LIMIT)
            source.readByteArray()
        }
    val xml =
        if (bytes.size >= 2 && (bytes[0] == 0xff.toByte() || bytes[0] == 0xfe.toByte())) {
            bytes.toString(Charsets.UTF_16)
        } else {
            bytes.toString(Charsets.UTF_8).trimStart('\uFEFF')
        }
    if (xml.contains("<!DOCTYPE", ignoreCase = true)) throw SAXException("Invalid Office document")
    SAXParserFactory
        .newInstance()
        .apply { isNamespaceAware = true }
        .newSAXParser()
        .xmlReader
        .apply {
            contentHandler = handler
            entityResolver = org.xml.sax.EntityResolver { _, _ -> throw SAXException("External entities are disabled") }
        }.parse(InputSource(StringReader(xml)))
}

internal class DocumentText {
    private val text = StringBuilder()
    private var clipped = false
    private var meaningful = false
    val full: Boolean get() = text.length >= SharedContentSummarizer.BODY_LIMIT

    fun append(
        value: String,
        body: Boolean = false,
    ) {
        if (body && value.isNotBlank()) meaningful = true
        val remaining = SharedContentSummarizer.BODY_LIMIT - text.length
        if (value.length > remaining) clipped = true
        text.append(value.take(remaining))
    }

    fun result(partial: Boolean = false): SharedFileText =
        SharedFileText(if (meaningful) text.toString().trim() else "", clipped || full || partial)
}

private class OfficeTextHandler(
    private val output: DocumentText,
) : DefaultHandler() {
    private var inText = false

    override fun startElement(
        uri: String,
        name: String,
        qName: String,
        attributes: Attributes,
    ) {
        when (name) {
            "t" -> inText = true
            "tab" -> output.append("\t")
            "br" -> output.append("\n")
        }
    }

    override fun characters(
        chars: CharArray,
        start: Int,
        length: Int,
    ) {
        if (inText && !output.full) output.append(String(chars, start, length), body = true)
    }

    override fun endElement(
        uri: String,
        name: String,
        qName: String,
    ) {
        when (name) {
            "t" -> inText = false
            "p", "tr" -> output.append("\n")
            "tc" -> output.append("\t")
        }
    }
}

private class SharedStringsHandler : DefaultHandler() {
    private val value = StringBuilder()
    private var inText = false
    val values = mutableListOf<String>()

    override fun startElement(
        uri: String,
        name: String,
        qName: String,
        attributes: Attributes,
    ) {
        if (name == "si") value.clear()
        if (name == "t") inText = true
    }

    override fun characters(
        chars: CharArray,
        start: Int,
        length: Int,
    ) {
        if (inText) value.append(chars, start, length)
    }

    override fun endElement(
        uri: String,
        name: String,
        qName: String,
    ) {
        if (name == "t") inText = false
        if (name == "si") values += value.toString()
    }
}

private class SpreadsheetHandler(
    private val output: DocumentText,
    private val strings: List<String>,
) : DefaultHandler() {
    private val value = StringBuilder()
    private var cell = ""
    private var cellType = ""
    private var inValue = false

    override fun startElement(
        uri: String,
        name: String,
        qName: String,
        attributes: Attributes,
    ) {
        when (name) {
            "c" -> {
                value.clear()
                cell = attributes.getValue("r").orEmpty()
                cellType = attributes.getValue("t").orEmpty()
            }

            "v", "t" -> {
                inValue = true
            }
        }
    }

    override fun characters(
        chars: CharArray,
        start: Int,
        length: Int,
    ) {
        if (inValue && !output.full) value.append(chars, start, length)
    }

    override fun endElement(
        uri: String,
        name: String,
        qName: String,
    ) {
        when (name) {
            "v", "t" -> {
                inValue = false
            }

            "row" -> {
                output.append("\n")
            }

            "c" -> {
                val raw = value.toString()
                val display = if (cellType == "s") raw.toIntOrNull()?.let(strings::getOrNull).orEmpty() else raw
                if (display.isNotBlank()) output.append("$cell $display\t", body = true)
            }
        }
    }
}

private const val PART_BYTES_LIMIT = 4 * 1024 * 1024L
private const val PART_LIMIT = 60
private val slidePart = Regex("""ppt/slides/slide(\d+)\.xml""")
private val sheetPart = Regex("""xl/worksheets/sheet(\d+)\.xml""")
