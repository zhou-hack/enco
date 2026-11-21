package xyz.her3.enco.device.share

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.xml.sax.SAXException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SharedOfficeReaderTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun readsWordParagraphsInOrder() =
        runBlocking {
            val file =
                office(
                    "word/document.xml" to
                        """
                        <w:document xmlns:w="urn:word">
                          <w:body>
                            <w:p><w:r><w:t>社团说明</w:t></w:r></w:p>
                            <w:p><w:r><w:t>周五19点&amp;签到。</w:t></w:r></w:p>
                          </w:body>
                        </w:document>
                        """.trimIndent(),
                )
            assertEquals(SharedFileText("社团说明\n周五19点&签到。"), readSharedOfficeFile(file))
        }

    @Test
    fun resolvesSpreadsheetSharedStringsAndNumbers() =
        runBlocking {
            val file =
                office(
                    "xl/sharedStrings.xml" to "<sst><si><t>报名数</t></si></sst>",
                    "xl/worksheets/sheet1.xml" to
                        """<worksheet><sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1"><v>36</v></c></row></sheetData></worksheet>""",
                )
            assertEquals(SharedFileText("工作表 1\nA1 报名数\tB1 36"), readSharedOfficeFile(file))
        }

    @Test(expected = SAXException::class)
    fun rejectsDocumentTypeDeclarations() {
        runBlocking {
            val file =
                office(
                    "word/document.xml" to
                        """<!DOCTYPE root [<!ENTITY hidden SYSTEM "urn:external-resource">]><root><t>&hidden;</t></root>""",
                )
            readSharedOfficeFile(file)
        }
    }

    private fun office(vararg parts: Pair<String, String>): File =
        files.newFile().also { archive ->
            ZipOutputStream(archive.outputStream()).use { zip ->
                for ((name, xml) in parts) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.toByteArray())
                    zip.closeEntry()
                }
            }
        }
}
