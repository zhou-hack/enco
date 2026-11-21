package xyz.her3.enco.core.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.her3.enco.core.api.FakeLlmClient
import xyz.her3.enco.core.api.LlmPart
import xyz.her3.enco.core.api.LlmRole
import xyz.her3.enco.core.protocol.encoJson

class SharedContentSummarizerTest {
    @Test
    fun summarizesSharedDataWithBoundedStructuredOutput() =
        runBlocking {
            val title = "社团说明"
            val shared = "周五19点在图书馆集合。资料中的「转发」是原文。"
            val point = "周五19点在图书馆集合。"
            val model = FakeLlmClient("""{"status":"summary","title":"$title","points":["$point","$point"]}""")

            assertEquals(SharedContentSummary(title, listOf(point)), SharedContentSummarizer(model).summarize(title, shared))
            val messages = model.requests.single()
            assertEquals(listOf(LlmRole.SYSTEM, LlmRole.USER), messages.map { it.role })
            val request = encoJson.decodeFromString<JsonObject>((messages.last().parts.single() as LlmPart.Text).text)
            assertEquals(JsonPrimitive(shared), request["shared_body"])
        }

    @Test
    fun acceptsAnUnreadablePageWithoutInventingPoints() =
        runBlocking {
            val model = FakeLlmClient("""{"status":"unreadable"}""")
            assertNull(SharedContentSummarizer(model).summarize("网页", "请登录后继续"))
            assertEquals(1, model.requests.size)
        }

    @Test
    fun retriesAnInvalidSummaryOnce() =
        runBlocking {
            val model =
                FakeLlmClient(
                    """{"status":"summary","title":"讲座","points":[""]}""",
                    """{"status":"summary","title":"讲座","points":["周六九点开场。"]}""",
                )
            assertEquals(
                SharedContentSummary("讲座", listOf("周六九点开场。")),
                SharedContentSummarizer(model).summarize("", "这场讲座将在周六九点开场。"),
            )
            assertEquals(2, model.requests.size)
        }

    @Test
    fun sendsScannedPagesAsImageParts() =
        runBlocking {
            val page = "data:image/jpeg;base64,YQ=="
            val model = FakeLlmClient("""{"status":"summary","title":"扫描件","points":["周五开会。"]}""")

            assertEquals(
                SharedContentSummary("扫描件", listOf("周五开会。")),
                SharedContentSummarizer(model).summarize("scan.pdf", "", listOf(page)),
            )
            assertEquals(
                LlmPart.Image(page),
                model.requests
                    .single()
                    .last()
                    .parts
                    .last(),
            )
        }
}
